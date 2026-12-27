import os
import tempfile
import unittest
import zipfile
from pathlib import Path
from scripts.package_classic_update import find_root, safe_path, write_archive
from scripts.generate_download_links import build_links

class ClassicPackageTest(unittest.TestCase):
    def test_layout_preserves_mode_and_file_bytes(self):
        with tempfile.TemporaryDirectory() as directory:
            base=Path(directory);root=base/'WePush';root.mkdir();file=root/'WePush';file.write_bytes(b'launcher');file.chmod(0o755)
            (root/'classic-update.identity').write_text('WePush Classic\n5.1.5\nlinux-x64\n')
            jar=root/'WePush-5.1.5-runnable.jar';jar.write_bytes(b'fixture jar')
            out=base/'update.zip';write_archive(root,out,'5.1.5','linux-x64')
            with zipfile.ZipFile(out) as z:
                self.assertEqual(z.read('app/WePush'), b'launcher')
                self.assertIn('version=5.1.5',z.read('layout.tsv').decode())
                self.assertEqual(z.read('app/WePush-5.1.5-runnable.jar'),b'fixture jar')
                if os.name != 'nt': self.assertIn('f\t755\tWePush\n',z.read('layout.tsv').decode())
    def test_unsafe_archive_names_and_external_link(self):
        for name in ('../outside','C:/outside','a\\b','a/CON','a/../b','a\tfile'):
            with self.assertRaises(ValueError):safe_path(name)
        if os.name != 'nt':
            with tempfile.TemporaryDirectory() as directory:
                base=Path(directory);root=base/'root';root.mkdir();outside=base/'outside';outside.write_text('keep');(root/'link').symlink_to(outside)
                with self.assertRaises(ValueError):write_archive(root,base/'archive.zip','5.1.5','linux-x64')
                self.assertEqual(outside.read_text(),'keep')
    def test_old_download_links_never_select_new_ota(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d);(p/'WePush-5.1.5-classic-update-mac-apple-silicon.zip').touch();(p/'WePush-5.1.5-mac-apple-silicon.dmg').touch()
            links=build_links(p,'v5.1.5');self.assertTrue(links['macSilicon'].endswith('.dmg'))
            (p/'WePush-5.1.5-mac-apple-silicon.dmg').unlink();self.assertEqual(build_links(p,'v5.1.5'),{})
    def test_ota_packaging_keeps_versioned_jar_separate(self):
        from xml.etree import ElementTree as ET
        root = ET.parse(Path(__file__).resolve().parents[1] / "pom.xml").getroot()
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        for profile_id, config in (("windows-x64", "winConfig"), ("linux-x64", "linuxConfig")):
            with self.subTest(profile=profile_id):
                profiles = [p for p in root.findall("m:profiles/m:profile", ns) if p.findtext("m:id", namespaces=ns) == profile_id]
                self.assertEqual(len(profiles), 1)
                self.assertEqual(profiles[0].findtext(f".//m:configuration/m:{config}/m:wrapJar", namespaces=ns), "false")

    def test_unique_native_image(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d);app=root/'WePush'/'WePush.app';app.mkdir(parents=True);self.assertEqual(find_root(root,'mac-apple-silicon'),app)
            (root/'WePush.app').mkdir();self.assertRaises(ValueError,find_root,root,'mac-apple-silicon')

if __name__=='__main__': unittest.main()
