import copy
import hashlib
import json
import os
from unittest.mock import patch
import tempfile
import unittest
from pathlib import Path
from scripts.release_evidence import classic_source_plan, create, records, verify_published
from scripts.generate_download_links import main as generate_links


class EvidenceTest(unittest.TestCase):
    def test_dual_hash_and_symlink_rejection(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            (directory / "test.bin").write_bytes(b"payload")
            self.assertEqual(records(directory), [{"name": "test.bin", "size": 7,
                "sha256": hashlib.sha256(b"payload").hexdigest(),
                "sha512": hashlib.sha512(b"payload").hexdigest()}])
            (directory / "link").symlink_to(directory / "test.bin")
            with self.assertRaises(ValueError):
                records(directory)

    def test_published_metadata_rejects_stale_and_tampered(self):
        evidence = {"tag": "v1.2.3", "assets": [{"name": "x.zip", "size": 1, "sha256": "a"*64}]}
        release = {"tag_name": "v1.2.3", "draft": False, "id": 1, "assets": [
            {"id": 2, "name": "x.zip", "size": 1, "digest": "sha256:" + "a"*64}]}
        self.assertTrue(verify_published(copy.deepcopy(evidence), release)["published_digests_verified"])
        for edit in ({"digest": "sha256:" + "b"*64}, {"size": 2}, {"name": "y.zip"}, {"id": 0}, {"digest": None}):
            changed = copy.deepcopy(release)
            changed["assets"][0].update(edit)
            with self.subTest(edit=edit), self.assertRaises(ValueError):
                verify_published(copy.deepcopy(evidence), changed)
        for edit in ({"tag_name": "v1.2.4"}, {"draft": True}, {"assets": []}):
            with self.subTest(edit=edit), self.assertRaises(ValueError):
                verify_published(copy.deepcopy(evidence), dict(release, **edit))

    def test_evidence_commit_and_source_identity(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {
            "GITHUB_REPOSITORY": "rememberber/WePush", "GITHUB_REF_NAME": "v1.2.3",
            "GITHUB_SHA": "a"*40, "GITHUB_RUN_ID": "42", "GITHUB_RUN_ATTEMPT": "1",
        }):
            directory = Path(tmp)
            (directory / "test.bin").write_bytes(b"payload")
            source = {"commit": "a"*40, "run_id": 42, "artifacts": [
                {"id": i, "digest": "sha256:"+"a"*64, "size_in_bytes": 42, "name": name}
                for i, name in enumerate(("mac-apple-silicon", "mac-intel", "windows-x64", "linux-x64"), 1)]}
            self.assertEqual(create(directory, "classic", source)["version"], "1.2.3")
            for altered in (dict(source, commit="b"*40), dict(source, run_id=43), dict(source, artifacts=[])):
                with self.assertRaises(ValueError):
                    create(directory, "classic", altered)

    def test_download_links_from_api_metadata_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, output = Path(tmp) / "assets.json", Path(tmp) / "links.json"
            source.write_text(json.dumps({"tag_name": "v1.2.3", "draft": False, "assets": [
                {"name": "WePush-1.2.3-linux-x64.deb"},
                {"name": "WePush-1.2.3-classic-update-linux-x64.zip"}]}))
            self.assertEqual(generate_links(["--release-json", str(source), "--tag", "v1.2.3", "--output", str(output)]), 0)
            self.assertEqual(json.loads(output.read_text()), {"linux":
                "https://github.com/rememberber/WePush/releases/download/v1.2.3/WePush-1.2.3-linux-x64.deb"})
            with self.assertRaises(ValueError):
                generate_links(["--release-json", str(source), "--tag", "v1.2.4", "--output", str(output)])

    def test_source_identity(self):
        commit = "a"*40
        data = [{"id": index, "name": name, "expired": False, "size_in_bytes": 42,
                 "digest": "sha256:" + "a"*64, "workflow_run": {"id": 99,
                    "head_sha": commit, "repository_id": 88, "head_repository_id": 88}}
                for index, name in enumerate(("mac-apple-silicon", "mac-intel", "windows-x64", "linux-x64"), 1)]
        self.assertEqual(classic_source_plan(data, 99, commit, 88), data)
        for edit in ({"id": 2}, {"digest": None}, {"expired": True}, {"name": "other"},
                     {"workflow_run": dict(data[0]["workflow_run"], head_sha="b"*40)},
                     {"workflow_run": dict(data[0]["workflow_run"], head_repository_id=12)}):
            altered = copy.deepcopy(data)
            altered[0].update(edit)
            with self.subTest(edit=edit), self.assertRaises(ValueError):
                classic_source_plan(altered, 99, commit, 88)


if __name__ == "__main__":
    unittest.main()
