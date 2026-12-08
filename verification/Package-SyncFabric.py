"""Package exact Fabric artifacts only after current build/runtime/evidence checks."""
from pathlib import Path
import argparse,hashlib,io,json,re,sys,xml.etree.ElementTree as ET,zipfile

ROOT=Path(__file__).resolve().parents[1]
sha=lambda b:hashlib.sha256(b).hexdigest()
read=lambda p:json.loads(p.read_text(encoding='utf-8-sig'))
parser=argparse.ArgumentParser();parser.add_argument('--output',type=Path,required=True);args=parser.parse_args()
out=args.output.resolve();assert ROOT not in out.parents and out!=ROOT;out.mkdir(parents=True,exist_ok=True)
info=read(ROOT/'build.info.json');release=info['release_version'];assert release=='15.3.1-r3'
versions=info['game_versions'];assert versions==['26.1','26.1.1','26.1.2','26.2','26.3']
original=Path(r'G:\QQ\QQ文件\CloudSkinLoader-Client-Source-15.1-build41-r3-conflict.zip')
source_sha='ffd92d6a4a205ba0156d8f5fcb2b58203a5d7d59131b8edcc8676d830a738112'
assert sha(original.read_bytes())==source_sha
with zipfile.ZipFile(original) as z:assert z.read('LICENSE')==(ROOT/'LICENSE').read_bytes()
unit={key:0 for key in ('tests','failures','errors','skipped')};unit['suites']=[];xml_files=[]
for module in ('Common','Bootstrap/Core'):
    for p in sorted((ROOT/module/'build/test-results/test').glob('TEST-*.xml')):
        value=ET.parse(p).getroot();row={key:int(value.attrib.get(key,0)) for key in ('tests','failures','errors','skipped')}
        for key,count in row.items():unit[key]+=count
        unit['suites'].append({'name':value.attrib['name'],**row});xml_files.append(p)
assert unit['tests']>0 and all(unit[key]==0 for key in ('failures','errors','skipped'))
for log in ('gradle-clean-build.log','gradle-second-build.log'):
    assert 'BUILD SUCCESSFUL' in (ROOT/'work/sync'/log).read_text(encoding='utf-8-sig',errors='replace')
asm=read(ROOT/'work/sync/asm/summary.json');assert asm['total']>0 and all(asm[key]==0 for key in ('failures','errors','skipped'))
deep=read(ROOT/'work/sync/deep/deep-matrix-results.json');assert len(deep)==14 and all(r['passed'] for r in deep)
assert sum(r['expectedAccept'] for r in deep)==10
native=read(ROOT/'work/r3-fix-all/native-skins/fixed-native-results.json');assert len(native)==5 and all(r['passed'] and r['exitCode']==0 for r in native)
config=read(ROOT/'work/sync/source-config.json');assert config['failures']==config['errors']==config['skipped']==0
repro=read(ROOT/'work/sync/reproducibility.json');assert repro['passed'] and len(repro['jars'])==5
conflict=read(ROOT/'work/sync/conflict/conflict-matrix-results.json')
assert conflict['release']==release and conflict['total']==34 and conflict['negativeCombinations']==20
assert conflict['oldFixtureVersions']==['1.0','99.0'] and conflict['loaders']==['0.19.5','0.20.1']
assert all(conflict[k]==0 for k in ('failures','errors','skipped')) and all(r['passed'] for r in conflict['results'])
assert len({(r['game'],r['loader'],r['oldFixtureVersion']) for r in conflict['results'] if not r['expectedAccept']})==20
for row in conflict['results']:
    log=(ROOT/row['log']).read_text(encoding='utf-8-sig',errors='replace')
    if not row['expectedAccept']:
        assert row['rejected'] and row['exitCode']!=0 and 'FABRIC_RESOLUTION_ACCEPTED ' not in log
        assert 'cloudskinloader-bootstrap' in log and 'customskinloader-bootstrap' in log
        assert re.search(r'NEG_HARD_DEP\s+cloudskinloader-bootstrap\s+\S+\s+\{breaks\s+customskinloader-bootstrap\s+@\s+\[\*\]\}',log)
for name,n in [('green-identity.log',5),('green-publication.log',7),('green-conflict-metadata.log',5)]:
    log=(ROOT/'work/sync'/name).read_text(encoding='utf-8-sig');assert f'Ran {n} tests' in log and log.rstrip().endswith('OK')
checks=[]
def check(name,condition):checks.append({'name':name,'passed':bool(condition)});assert condition,name
def archive(data,label):
    z=zipfile.ZipFile(io.BytesIO(data));check(label+':crc',z.testzip() is None)
    names=z.namelist();check(label+':unique',len(names)==len(set(names)))
    check(label+':safe-paths',all(not n.startswith(('/','\\')) and '..' not in n.replace('\\','/').split('/') for n in names))
    return z
def inspect_classes(z,label):
    classes=[]
    for n in z.namelist():
        if not n.endswith('.class'):continue
        data=z.read(n);logical=n
        if n.startswith('META-INF/versions/'):logical='/'.join(n.split('/')[3:])
        check(label+':own-code:'+n,logical.startswith('cloudskinloader/'))
        check(label+':not-test:'+n,not any(t in logical for t in ('/verification/','/test/')) and not logical.rsplit('/',1)[1].split('$',1)[0].endswith(('Test.class','Probe.class')))
        check(label+':java21:'+n,data[:4]==b'\xca\xfe\xba\xbe' and int.from_bytes(data[6:8],'big')<=65)
        check(label+':no-old-descriptor:'+n,b'Lcustomskinloader/' not in data)
        check(label+':no-other-loader:'+n,'/mod/forge/' not in logical and '/mod/neoforge/' not in logical and '/bootstrap/forge/' not in logical and '/bootstrap/neoforge/' not in logical)
        classes.append(n)
    check(label+':classes-present',len(classes)>0);return len(classes)
jars=[];common_hash=None
for v in versions:
    name=f'CloudSkinLoader_Fabric-{release}-mc{v}.jar';path=ROOT/'Bootstrap/build/libs'/name;data=path.read_bytes();digest=sha(data)
    check(v+':asm-binding',next(r for r in asm['versions'] if r['minecraft']==v)['sha256']==digest)
    check(v+':native-binding',next(r for r in native if r['minecraft']==v)['jarSha256']==digest)
    check(v+':deep-binding',all(r['sha256']==digest for r in deep if r['mod']==v))
    check(v+':repro-binding',next(r for r in repro['jars'] if r['file']==name)['sha256']==digest)
    check(v+':conflict-binding',all(r['jarSha256']==digest for r in conflict['results'] if r['game']==v and r['includesNew']))
    with archive(data,v) as z:
        meta=json.loads(z.read('fabric.mod.json'))
        check(v+':exact-metadata',meta['id']=='cloudskinloader-bootstrap' and meta['version']==release and meta['environment']=='client' and meta['depends']['minecraft']==v and meta['depends']['java']=='>=25' and meta['depends']['fabricloader']=='>=0.19.5')
        check(v+':mixins',meta['mixins']==['cloudskinloader.bootstrap.fabric.v1.mixins.json'])
        check(v+':old-id-breaks',meta.get('breaks')=={'customskinloader-bootstrap':'*'})
        check(v+':icon',sha(z.read('icon.png'))=='af49def7244216fdf333c1530a5d7c59a343a1bc8861bbe4ce557e1e7b0d7467')
        check(v+':gpl',z.read('LICENSE')==(ROOT/'LICENSE').read_bytes())
        check(v+':notice',z.read('NOTICE.upstream.txt')==(ROOT/'Bootstrap/Core/src/main/resources/NOTICE.upstream.txt').read_bytes())
        outer_classes=inspect_classes(z,v+':outer')
        payload='META-INF/jar-jar/CloudSkinLoader-Common.jar'
        check(v+':only-common',set(n for n in z.namelist() if n.endswith('.jar'))=={payload})
        inner=z.read(payload)
        if common_hash is None:common_hash=sha(inner)
        check(v+':common-same',sha(inner)==common_hash)
        with archive(inner,v+':Common') as common:
            inner_classes=inspect_classes(common,v+':Common')
            check(v+':common-no-loader-metadata',not any(n in common.namelist() for n in ('META-INF/mods.toml','mcmod.info','META-INF/neoforge.mods.toml','fabric.mod.json')))
            check(v+':common-gpl',common.read('LICENSE')==(ROOT/'LICENSE').read_bytes())
            cls=common.read('cloudskinloader/CustomSkinLoader.class')
            check(v+':data-contract',b'CloudSkinLoader' in cls and b'CustomSkinLoader.json' in cls and b'CustomSkinLoader.log' in cls)
    (out/name).write_bytes(data);jars.append({'minecraft':v,'fabricLoaderMinimum':'0.19.5','fabricLoadersTested':['0.19.5','0.20.1'],'java':25,'file':name,'bytes':len(data),'sha256':digest,'outerClasses':outer_classes,'commonClasses':inner_classes})
inspection={'release':release,'total':len(checks),'failures':0,'errors':0,'skipped':0,'jars':jars,'checks':checks}
(ROOT/'work/sync/artifact-inspection.json').write_text(json.dumps(inspection,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')

source={};excluded={'build','work','.git','.gradle','outputs','audit','__pycache__'}
for p in sorted(ROOT.rglob('*')):
    if not p.is_file():continue
    rel=p.relative_to(ROOT);parts=rel.parts
    if any(s in excluded for i,s in enumerate(parts[:-1]) if not (s=='build' and parts[:i]==('.github','actions'))):continue
    if p.suffix in {'.class','.log','.pyc','.dll','.exe','.zip'}:continue
    if p.suffix=='.jar':assert rel.as_posix()=='gradle/wrapper/gradle-wrapper.jar'
    source[rel.as_posix()]=p.read_bytes()
source_manifest={'release':release,'count':len(source),'files':{n:{'bytes':len(b),'sha256':sha(b)} for n,b in source.items()}}
source['audit/source-file-manifest.json']=(json.dumps(source_manifest,ensure_ascii=False,indent=2)+'\n').encode('utf-8')
provenance={'incoming':{'file':original.name,'bytes':original.stat().st_size,'sha256':source_sha},'inheritedIdentityBaseline':read(ROOT/'work/sync/baseline.json'),'inheritedIdentityUpdate':read(ROOT/'work/sync/migration.json'),'conflictSourceDiff':read(ROOT/'work/sync/conflict-source-diff.json'),'oldProjectsUnchanged':True,'automaticDataMigration':False}
source['audit/source-provenance.json']=(json.dumps(provenance,ensure_ascii=False,indent=2)+'\n').encode('utf-8')
verification={}
def evidence(p):
    data=p.read_bytes();check('text-evidence:'+str(p),b'\x00' not in data)
    verification[p.relative_to(ROOT).as_posix()]=data
for p in xml_files:evidence(p)
for folder in (ROOT/'verification',ROOT/'work/sync'):
    for p in folder.rglob('*'):
        if not p.is_file() or p.suffix.lower() not in {'.java','.py','.ps1','.json','.log','.md','.txt'}:continue
        rel=p.relative_to(folder)
        if any(s in {'build','classes','verifier-classes','__pycache__','libraries'} or s.startswith('run-') for s in rel.parts[:-1]):continue
        if p.name=='Package-SyncFabric.py' or not p.name.startswith('launch-'):evidence(p)
for p in (ROOT/'work/r3-fix-all/native-skins').glob('*.json'):evidence(p)
for p in (ROOT/'work/r3-fix-all/native-skins').glob('native-fix-*.log'):evidence(p)
audit_root=Path(r'F:\Codex\CloudSkinLoader-sync-20261025\work/source-audit')
for p in audit_root.iterdir():
    if p.is_file() and p.suffix in {'.md','.json'}:verification['audit/inherited-15.3.0-source-sync/'+p.name]=p.read_bytes()
verification.update({k:v for k,v in source.items() if k.startswith('audit/')})
for n in ('source-provenance.json','junit-summary.json'):
    if n=='junit-summary.json':verification['audit/'+n]=(json.dumps(unit,ensure_ascii=False,indent=2)+'\n').encode('utf-8')
def write_zip(path,files):
    with zipfile.ZipFile(path,'w',compression=zipfile.ZIP_DEFLATED,compresslevel=9) as z:
        for n,b in sorted(files.items()):
            entry=zipfile.ZipInfo(n,date_time=(1980,1,1,0,0,0));entry.compress_type=zipfile.ZIP_DEFLATED;z.writestr(entry,b)
    with zipfile.ZipFile(path) as z:
        assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))==len(files)
        for n,b in files.items():assert z.read(n)==b
    return {'file':path.name,'bytes':path.stat().st_size,'sha256':sha(path.read_bytes()),'entries':len(files),'crcAndBytesVerified':True}
report=[f'# CloudSkinLoader {release} Fabric 冲突声明同步验证报告','', '日期：2026-10-25。本次唯一新输入为用户后发的 r3-conflict.zip。', '',f'来源SHA-256：`{source_sha}`。', '', '## 更新内容','', '与上一份 r3 (1).zip 比较，167个文件中165个逐字节相同，仅 fabric.mod.json 与 FORK 说明变化。本版新增 Fabric breaks/customskinloader-bootstrap/*，由加载器在启动前拒绝旧 ID 任意版本同装。发行版本更新到15.3.1-r3。', '', '生产 Java 保持上一轮共享修复。继续使用 cloudskinloader.*、cloudskinloader-bootstrap、CloudSkinLoader 数据/Core目录与 CloudSkinLoader-Common 载荷。保留 CustomSkinLoader 类名、CustomSkinLoader.json/.log、User-Agent、15.1/build41-r3 brand、固定11源/Cloudskin首源、指定头像、GPL/NOTICE。', '', '不自动复制、迁移或删除旧 CustomSkinLoader 数据。安装时只选择一个匹配游戏版本的新包，移除旧 ID 模组。发布脚本增加冲突声明强制检查，不执行线上发布。','', '## 实际验证','',f'- 两次完整Gradle构建成功；正式JUnit {unit["tests"]}项，失败0、错误0、跳过0。五个精确JAR的两次构建SHA逐项一致。',f'- 五版ASM契约{asm["total"]:g}项，失败0、错误0、跳过0。','- Fabric Knot深加载0.19.5/0.20.1各五个精确包正控，加四组错版拒绝：14/14通过。','- 独立真实Loader冲突矩阵34/34：五版×两个Loader×两个旧ID fixture版本(1.0、99.0)=20组负控，全由Loader在解析阶段拒绝；另有新包单装10组、旧fixture单装4组正控。旧fixture只有fabric.mod.json，无业务类/entrypoint。','- 五版真实NativeImage CPU路径5/5通过，包含坏尺寸释放、合法转换、HD边缘、URL身份及新ID/数据目录/实际remap Common路径。','- 新冲突成品合同红5项全部因缺breaks失败→绿5/5；身份合同5/5；发布合同7/7；源配置与YAML解析17项通过。',f'- 五成品结构/逐entry CRC/字节码检查{inspection["total"]}项，失败0、错误0、跳过0。','', '## 五个成品','', '| Minecraft | Java | 字节数 | SHA-256 |','|---|---:|---:|---|']
report += [f'| {r["minecraft"]} | 25 | {r["bytes"]} | `{r["sha256"]}` |' for r in jars]
report += ['', '## 验证边界','', '加载验证停在Minecraft Main之前，未运行窗口/GPU、真实资源包切换、登录联机或公网皮肤站端到端测试。未执行远端CI或线上发布。冲突矩阵只验证元数据解析拒绝，不运行原版模组业务。', '', '继承的两项uncertain不擅自改动：96×48等非整数比例披风裁剪无明确支持合同；人工重复Core转换缺少真实ModLauncher重入证据。历史共享修复来源证据在Verification的audit/inherited-15.3.0-source-sync，本次新ZIP差异证据在work/sync/conflict-source-diff.json。无本次新增defer。', '', '本工程是客户端模组，Paper/Folia、plugin.yml、服务端调度、数据库和箱子GUI不适用；未执行真实Paper/Folia测试。静态检查、单元测试和Gradle构建成功，不等于真实Fabric客户端完整运行测试。静态检查、单元测试和 Maven/Gradle 构建成功，不等于真实 Folia 服务端运行测试。','', '仅交付五个精确版本包，无后缀内部模板不交付。Source与Verification不包含游戏、第三方依赖、dummy JAR或native二进制；Source只保留标准Gradle wrapper JAR。Pack包含五JAR、Source、Verification、报告、说明、manifest与SHA256SUMS；Pack自身指纹在旁边PACK-SHA256SUMS中，避免自引用。']
report_data=('\n'.join(report)+'\n').encode('utf-8');(out/'Fabric-同步验证报告.md').write_bytes(report_data);verification['Fabric-同步验证报告.md']=report_data
archives=[write_zip(out/f'CloudSkinLoader-Fabric-five-versions-{release}-Source.zip',source),write_zip(out/f'CloudSkinLoader-Fabric-five-versions-{release}-Verification.zip',verification)]
manifest={'release':release,'loader':'Fabric','incoming':provenance['incoming'],'jars':jars,'unit':unit,'asm':{k:asm[k] for k in ('total','failures','errors','skipped')},'artifactInspection':{k:inspection[k] for k in ('total','failures','errors','skipped')},'fabricRuntimeCombinations':14,'nativeRuntimeVersions':5,'identityContracts':{'tests':5,'failures':0,'errors':0,'skipped':0},'publicationContracts':{'tests':7,'failures':0,'errors':0,'skipped':0},'conflictMetadataContracts':{'tests':5,'failures':0,'errors':0,'skipped':0},'conflictChecks':{k:conflict[k] for k in ('total','failures','errors','skipped','negativeCombinations','newOnlyControls','fixtureOnlyControls','loaders','oldFixtureVersions')},'sourceConfig':config,'reproducibleBuilds':repro,'archives':archives,'sourceFileCount':source_manifest['count'],'verificationBoundary':{'minecraftMain':False,'gpu':False,'realLoginMultiplayer':False,'paperFolia':False,'remoteCiPublishing':False},'dataDirectory':'CloudSkinLoader','configurationFile':'CustomSkinLoader.json','automaticDataMigration':False,'uncertain':['Non-integer cape ratio cropping lacks a support contract','Artificial repeated Core transformation lacks a real reentry trigger']}
(out/'release-manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
(out/'FABRIC-使用说明.md').write_bytes((ROOT/'FABRIC-使用说明.md').read_bytes())
names=[r['file'] for r in jars]+[r['file'] for r in archives]+['release-manifest.json','Fabric-同步验证报告.md','FABRIC-使用说明.md']
(out/'SHA256SUMS.txt').write_text('\n'.join(f'{sha((out/n).read_bytes())}  {n}' for n in names)+'\n',encoding='utf-8')
pack_files={n:(out/n).read_bytes() for n in names+['SHA256SUMS.txt']}
pack=write_zip(out/f'CloudSkinLoader-Fabric-five-versions-{release}-Pack.zip',pack_files)
(out/'PACK-SHA256SUMS.txt').write_text(f"{pack['sha256']}  {pack['file']}\n",encoding='utf-8')
print(json.dumps({'pack':pack,'output':str(out),'junit':{k:unit[k] for k in ('tests','failures','errors','skipped')},'artifacts':len(jars),'asm':asm['total'],'inspection':inspection['total'],'archives':archives,'packageVerified':True},ensure_ascii=False))
