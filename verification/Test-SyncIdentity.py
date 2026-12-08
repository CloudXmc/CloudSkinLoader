"""Incoming source identity contracts; independent from the game compatibility matrix."""
import json
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[1]
class SyncIdentityTest(unittest.TestCase):
    def test_fabric_identifier_matches_the_new_source(self):
        value=json.loads((ROOT/'Bootstrap/FabricV1/src/main/resources/fabric.mod.json').read_text(encoding='utf-8-sig'))
        self.assertEqual('cloudskinloader-bootstrap',value['id'])
        self.assertEqual(['cloudskinloader.bootstrap.fabric.v1.mixins.json'],value['mixins'])
    def test_runtime_classes_and_service_mapping_use_isolated_namespace(self):
        self.assertTrue((ROOT/'Common/src/main/java/cloudskinloader/CustomSkinLoader.java').is_file())
        self.assertFalse((ROOT/'Common/src/main/java'/('custom'+'skinloader')).exists())
        mapping=(ROOT/'Bootstrap/Core/src/main/resources/cloudskinloader/mapping.xml').read_text(encoding='utf-8')
        self.assertNotIn('custom'+'skinloader/',mapping)
    def test_data_directory_is_new_but_configuration_and_protocol_are_unchanged(self):
        path=ROOT/'Common/src/main/java/cloudskinloader/CustomSkinLoader.java'
        self.assertTrue(path.is_file())
        self.assertIn('"CloudSkinLoader"',path.read_text(encoding='utf-8'))
        config=(ROOT/'Common/src/main/java/cloudskinloader/config/Config.java').read_text(encoding='utf-8')
        self.assertIn('CustomSkinLoader.json',config)
        brand=(ROOT/'Bootstrap/FabricV1/src/main/java/cloudskinloader/bootstrap/fabric/v1/mixin/ClientBrandMixin.java').read_text(encoding='utf-8')
        self.assertIn('|cloudskinloader:15.1.41-r3|',brand)
    def test_nested_payload_uses_cloud_name_without_renaming_the_class(self):
        self.assertIn("rename { 'CloudSkinLoader-Common.jar' }",(ROOT/'Bootstrap/build.gradle').read_text(encoding='utf-8'))
        source=ROOT/'Bootstrap/Core/src/main/java/cloudskinloader/bootstrap/installer/CommonJarInstaller.java'
        self.assertTrue(source.is_file())
        value=source.read_text(encoding='utf-8')
        self.assertIn('"CloudSkinLoader-Common.jar"',value)
        self.assertIn('resolve("CloudSkinLoader")',value)
    def test_release_version_and_existing_five_targets(self):
        info=json.loads((ROOT/'build.info.json').read_text(encoding='utf-8-sig'))
        self.assertEqual('cloudskinloader',info['mod_group'])
        self.assertEqual('15.3.1-r3',info['release_version'])
        self.assertEqual(['26.1','26.1.1','26.1.2','26.2','26.3'],info['game_versions'])
if __name__=='__main__':unittest.main(verbosity=2)
