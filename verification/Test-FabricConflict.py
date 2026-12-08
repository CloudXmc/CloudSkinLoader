"""Every exact Fabric artifact must reject all versions of the legacy mod ID."""
from pathlib import Path
import json,os,unittest,zipfile
ROOT=Path(__file__).resolve().parents[1]
INFO=json.loads((ROOT/'build.info.json').read_text(encoding='utf-8-sig'))
RELEASE=INFO['release_version']+('-SNAPSHOT' if os.environ.get('CSL_BUILD_TYPE')=='snapshot' else '')
class FabricConflictContractTest(unittest.TestCase):
    def check_artifact(self,version):
        artifact=ROOT/'Bootstrap/build/libs'/f'CloudSkinLoader_Fabric-{RELEASE}-mc{version}.jar'
        with zipfile.ZipFile(artifact) as archive:
            metadata=json.loads(archive.read('fabric.mod.json'))
        self.assertEqual({'customskinloader-bootstrap':'*'},metadata.get('breaks'),artifact.name)
        self.assertEqual(version,metadata['depends']['minecraft'])
        self.assertEqual('cloudskinloader-bootstrap',metadata['id'])
for version in INFO['game_versions']:
    setattr(FabricConflictContractTest,'test_conflict_'+version.replace('.','_'),lambda self,version=version:self.check_artifact(version))
if __name__=='__main__':unittest.main(verbosity=2)
