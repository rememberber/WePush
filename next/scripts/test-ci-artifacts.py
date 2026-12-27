#!/usr/bin/env python3
"""Network-free regression tests for fail-closed CI promotion."""
import copy
import hashlib
import importlib.util
import io
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch
import zipfile

spec = importlib.util.spec_from_file_location("ci_artifacts", Path(__file__).with_name("ci-artifacts.py"))
ci = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ci)
SHA = "a" * 40
VERSION = "1.7.3"
REPO = 30


def valid_run():
    return dict(id=1, workflow_id=2, path=ci.WORKFLOW, head_sha=SHA, head_branch="develop",
                event="push", status="completed", conclusion="success", repository={"id": REPO},
                head_repository={"id": REPO})


def valid_artifacts():
    return [dict(id=i, name=name, expired=False, digest="sha256:" + "b" * 64, size_in_bytes=100,
                 workflow_run=dict(id=1, head_sha=SHA, head_branch="develop", repository_id=REPO,
                                   head_repository_id=REPO)) for i, name in enumerate(ci.groups(VERSION), 1)]


def fixture_zip(entries):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as z:
        for name, body in entries:
            z.writestr(name, body)
    return data.getvalue()


class PromotionTest(unittest.TestCase):
    def test_exact_same_repo_success(self):
        self.assertTrue(ci.trusted_run(valid_run(), REPO, SHA, 2, "develop"))
        for field, value in [("head_sha", "b"*40), ("head_branch", "feature"), ("event", "pull_request"),
                             ("conclusion", "failure"), ("status", "in_progress"), ("path", "other.yml"),
                             ("workflow_id", 9), ("head_repository", {"id": 29}), ("repository", {"id": 29})]:
            with self.subTest(field=field):
                run = valid_run(); run[field] = value
                self.assertFalse(ci.trusted_run(run, REPO, SHA, 2, "develop"))

    def test_complete_job_set(self):
        jobs = [{"name": name, "status": "completed", "conclusion": "success"} for name in ci.JOBS]
        self.assertEqual(len(jobs), 16)
        self.assertTrue(ci.full_job_success(jobs))
        self.assertFalse(ci.full_job_success(jobs[:-1]))
        self.assertFalse(ci.full_job_success(jobs + [jobs[0]]))
        for conclusion in ("skipped", "cancelled", "failure", "neutral"):
            bad = copy.deepcopy(jobs); bad[0]["conclusion"] = conclusion
            self.assertFalse(ci.full_job_success(bad))

    def test_exact_artifact_set(self):
        valid = valid_artifacts()
        plan = ci.artifact_plan(valid, valid_run(), REPO, SHA, VERSION)
        self.assertEqual(len(plan["artifacts"]), 7)
        self.assertEqual(sum(len(v) for v in ci.groups(VERSION).values()), 17)
        for field, value in [("expired", True), ("name", "unexpected"), ("digest", None),
                             ("id", 0), ("size_in_bytes", 0), ("size_in_bytes", ci.MAX_ARCHIVE+1)]:
            bad = copy.deepcopy(valid); bad[0][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                ci.artifact_plan(bad, valid_run(), REPO, SHA, VERSION)
        for field, value in [("id", 2), ("head_sha", "b"*40), ("head_branch", "master"),
                             ("head_repository_id", 2), ("repository_id", 2)]:
            bad = copy.deepcopy(valid); bad[0]["workflow_run"][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                ci.artifact_plan(bad, valid_run(), REPO, SHA, VERSION)
        with self.assertRaises(ValueError):
            ci.artifact_plan(valid[:-1], valid_run(), REPO, SHA, VERSION)

    def test_valid_flat_extraction_and_reject_duplicate_or_traversal(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); archive = root / "archive.zip"; out = root / "out"; out.mkdir()
            archive.write_bytes(fixture_zip([("a.zip", b"actual data")]))
            ci.extract_flat(archive, out, {"a.zip"})
            self.assertEqual((out / "a.zip").read_bytes(), b"actual data")
            (out / "a.zip").unlink()
            for entries in ([('../a.zip', b'a')], [('a.zip', b'')], [('a.zip', b'a'), ('b.zip', b'b')]):
                archive.write_bytes(fixture_zip(entries))
                with self.assertRaises(ValueError):
                    ci.extract_flat(archive, out, {"a.zip"})
            with zipfile.ZipFile(archive, "w") as zipped:
                link = zipfile.ZipInfo("a.zip"); link.create_system = 3
                link.external_attr = (stat.S_IFLNK | 0o777) << 16
                zipped.writestr(link, "../outside")
            with self.assertRaises(ValueError):
                ci.extract_flat(archive, out, {"a.zip"})
            self.assertFalse(any(out.iterdir()))

    def test_download_integrity(self):
        body = b"zip artifact data"
        meta = dict(id=1, size_in_bytes=len(body), digest="sha256:" + hashlib.sha256(body).hexdigest())
        api = ci.API("owner/repo", "fake")
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "archive.zip"
            with patch.object(api, "open", return_value=io.BytesIO(body)):
                api.download(meta, path)
            self.assertEqual(path.read_bytes(), body)
            path.unlink()
            for payload in (b"x"*len(body), body[:-1], body+b"x"):
                with patch.object(api, "open", return_value=io.BytesIO(payload)), self.assertRaises(ValueError):
                    api.download(meta, path)
                path.unlink()

    def test_resolve_never_uses_skipped_or_foreign_run(self):
        class FakeAPI:
            def json(self, path):
                if path == "/workflows/next-ci.yml": return {"id": 2}
                if '/runs?' in path:
                    foreign = valid_run(); foreign["head_repository"] = {"id": 9}
                    return {"workflow_runs": [foreign, valid_run()]}
                if '/jobs?' in path:
                    return {"jobs": [{"name": name, "status": "completed", "conclusion": "success"} for name in ci.JOBS]}
                if '/artifacts?' in path: return {"artifacts": valid_artifacts()}
                raise AssertionError(path)
        self.assertEqual(ci.resolve(FakeAPI(), REPO, SHA, VERSION, ["develop"])["run_id"], 1)
        fake = FakeAPI(); old = fake.json
        fake.json = lambda path: {"jobs": [{"name": "Check exact commit reuse", "status": "completed", "conclusion": "success"}]} if '/jobs?' in path else old(path)
        self.assertIsNone(ci.resolve(fake, REPO, SHA, VERSION, ["develop"]))

    def test_download_all_exact_verified_assets(self):
        payloads = {}
        artifacts = valid_artifacts()
        for item in artifacts:
            payload = fixture_zip([(name, name.encode()) for name in sorted(ci.groups(VERSION)[item["name"]])])
            payloads[item["id"]] = payload
            item["size_in_bytes"] = len(payload)
            item["digest"] = "sha256:" + hashlib.sha256(payload).hexdigest()
        plan = ci.artifact_plan(artifacts, valid_run(), REPO, SHA, VERSION)
        api = ci.API("owner/repo", "fake")
        def open_archive(path):
            ident = int(path.split("/")[2])
            return io.BytesIO(payloads[ident])
        with tempfile.TemporaryDirectory() as directory, patch.object(api, "open", side_effect=open_archive):
            output = Path(directory) / "release-assets"
            ci.download(api, plan, SHA, VERSION, "all", output)
            names = set().union(*ci.groups(VERSION).values())
            self.assertEqual({path.name for path in output.iterdir()}, names)
            for name in names:
                self.assertEqual((output / name).read_bytes(), name.encode())
            with self.assertRaises(ValueError):
                ci.download(api, plan, SHA, VERSION, "all", output)

    def test_reject_wrong_plan_before_any_io(self):
        plan = ci.artifact_plan(valid_artifacts(), valid_run(), REPO, SHA, VERSION)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "never-created"
            with self.assertRaises(ValueError):
                ci.download(None, plan, "b"*40, VERSION, "all", output)
            self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
