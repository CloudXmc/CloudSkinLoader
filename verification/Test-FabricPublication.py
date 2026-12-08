"""Offline exact Fabric staging and release metadata regression."""
from pathlib import Path
import json,os,shutil,subprocess,tempfile,unittest,zipfile
ROOT=Path(__file__).resolve().parents[1]
PS=shutil.which('pwsh') or shutil.which('powershell')
VERSIONS=['26.1','26.1.1','26.1.2','26.2','26.3']
class PublicationTest(unittest.TestCase):
    def fixture(self,missing=None,bad=None,extra=False,conflict=True):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup);root=Path(tmp.name)
        scripts=root/'.github/scripts';scripts.mkdir(parents=True)
        for p in (ROOT/'.github/scripts').glob('*.ps1'):shutil.copyfile(p,scripts/p.name)
        (root/'build.info.json').write_text(json.dumps({'mod_name':'CloudSkinLoader','edition':'Fabric','release_version':'15.3.1-r3','game_versions':VERSIONS,'loaders':['fabric'],'java':[25]}),encoding='utf-8')
        artifacts=root/'artifacts';artifacts.mkdir()
        for v in VERSIONS:
            if v==missing:continue
            with zipfile.ZipFile(artifacts/f'CloudSkinLoader_Fabric-15.3.1-r3-mc{v}.jar','w') as z:
                z.writestr('fabric.mod.json',json.dumps({'id':'cloudskinloader-bootstrap','version':'15.3.1-r3','environment':'client','breaks':{'customskinloader-bootstrap':'*'} if conflict else {},'depends':{'minecraft':bad if v=='26.1' and bad else v,'java':'>=25','fabricloader':'>=0.19.5'}}))
        if extra:(artifacts/'CloudSkinLoader_Fabric-15.3.1-r3.jar').write_bytes(b'template')
        return root,artifacts
    def run_script(self,root,script,args):
        return subprocess.run([PS,'-NoProfile','-File',str(root/'.github/scripts'/script),*map(str,args)],cwd=root,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding='utf-8',errors='replace',timeout=30)
    def test_five_exact_versions_remain_distinct_and_fabric_only(self):
        root,artifacts=self.fixture();r=self.run_script(root,'Get-PublishInfo.ps1',['-ArtifactDir',artifacts]);self.assertEqual(0,r.returncode,r.stdout)
        detail=json.loads((artifacts/'detail.json').read_text(encoding='utf-8-sig'))
        self.assertEqual(set(VERSIONS),set(detail['details']))
        for v,row in detail['details'].items():self.assertEqual({'Fabric'},set(row));self.assertTrue(row['Fabric'].endswith(f'-mc{v}.jar'))
    def test_missing_artifact_is_rejected_before_index(self):
        root,artifacts=self.fixture(missing='26.1.1');r=self.run_script(root,'Get-PublishInfo.ps1',['-ArtifactDir',artifacts]);self.assertNotEqual(0,r.returncode);self.assertFalse((artifacts/'latest.json').exists())
    def test_wrong_target_is_rejected(self):
        root,artifacts=self.fixture(bad='26.3');r=self.run_script(root,'Get-PublishInfo.ps1',['-ArtifactDir',artifacts]);self.assertNotEqual(0,r.returncode)
    def test_missing_conflict_rule_is_rejected_before_index(self):
        root,artifacts=self.fixture(conflict=False);r=self.run_script(root,'Get-PublishInfo.ps1',['-ArtifactDir',artifacts]);self.assertNotEqual(0,r.returncode);self.assertFalse((artifacts/'latest.json').exists())
    def test_build_template_is_rejected(self):
        root,artifacts=self.fixture(extra=True);r=self.run_script(root,'Get-PublishInfo.ps1',['-ArtifactDir',artifacts]);self.assertNotEqual(0,r.returncode)
    def test_stage_copies_only_exact_five(self):
        root,artifacts=self.fixture(extra=True);dest=root/'stage';r=self.run_script(root,'Stage-FabricArtifacts.ps1',['-SourceDir',artifacts,'-ArtifactDir',dest]);self.assertEqual(0,r.returncode,r.stdout);self.assertEqual(5,len(list(dest.glob('*.jar'))))
    def test_all_local_actions_exist(self):
        for p in (ROOT/'.github/workflows').glob('*.yml'):
            for line in p.read_text(encoding='utf-8').splitlines():
                if 'uses: ./' in line:self.assertTrue((ROOT/line.split('uses: ./',1)[1].strip()/'action.yml').exists())
if __name__=='__main__':unittest.main(verbosity=2)
