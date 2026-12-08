"""Parse source configuration and all source YAML, including the local build action."""
from pathlib import Path
import json,sys,tomllib,xml.etree.ElementTree as ET
ROOT=Path(__file__).resolve().parents[1]
if (ROOT/'work/python').is_dir():sys.path.insert(0,str(ROOT/'work/python'))
import yaml
checks=[]
for p in sorted(ROOT.rglob('*')):
    if not p.is_file() or p.suffix not in {'.json','.yml','.yaml','.toml','.xml'}:continue
    rel=p.relative_to(ROOT);parts=rel.parts
    if any(x in {'work','build','.gradle','.git','outputs'} for i,x in enumerate(parts[:-1]) if not (x=='build' and parts[:i]==('.github','actions'))):continue
    text=p.read_text(encoding='utf-8-sig')
    if p.suffix in {'.yml','.yaml'}:yaml.safe_load(text)
    elif p.suffix=='.json':json.loads(text)
    elif p.suffix=='.toml':tomllib.loads(text)
    else:ET.fromstring(text)
    checks.append(rel.as_posix())
assert '.github/actions/build/action.yml' in checks
for p in (ROOT/'.github/workflows').glob('*.yml'):
    for line in p.read_text(encoding='utf-8').splitlines():
        if 'uses: ./' in line:
            name=line.split('uses: ./',1)[1].strip()
            assert any((ROOT/name/file).is_file() for file in ('action.yml','action.yaml')),name
result={'total':len(checks),'failures':0,'errors':0,'skipped':0,'files':checks,'yamlParser':'PyYAML '+yaml.__version__,'remoteWorkflowsExecuted':False}
out=ROOT/'work/sync/source-config.json';out.parent.mkdir(parents=True,exist_ok=True);out.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
print('FABRIC_SOURCE_CONFIG_OK',len(checks))
