"""Exercise real Knot resolution of metadata-only old-ID fixtures, without Minecraft Main."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import hashlib,json,re,shutil,subprocess,zipfile

ROOT=Path(__file__).resolve().parents[2]
REPORT=ROOT/'work/sync/conflict'
JAVA=Path(r'F:\Codex\.tools\jdk25\jdk-25.0.4.1+1')
INFO=json.loads((ROOT/'build.info.json').read_text(encoding='utf-8-sig'))
VERSIONS=INFO['game_versions'];LOADERS=['0.19.5','0.20.1'];OLD=['1.0','99.0']
REPORT.mkdir(parents=True,exist_ok=True)
CLASSES=REPORT/'classes';CLASSES.mkdir(exist_ok=True)
sha=lambda path,kind='sha256':hashlib.new(kind,path.read_bytes()).hexdigest()
loadercp=lambda version:(ROOT/f'work/smoke/classpath-{version}.txt').read_text(encoding='utf-8-sig').strip()
subprocess.run([str(JAVA/'bin/javac.exe'),'--release','21','-encoding','UTF-8','-cp',loadercp(LOADERS[0]),'-d',str(CLASSES),str(ROOT/'verification/smoke/ConflictResolutionSmoke.java')],check=True)
fixture={}
for version in OLD:
    metadata={'schemaVersion':1,'id':'customskinloader-bootstrap','version':version,'name':'Metadata-only old-ID resolution fixture','environment':'client'}
    p=REPORT/f'old-id-{version}.json';p.write_text(json.dumps(metadata,indent=2)+'\n',encoding='utf-8')
    jar=REPORT/f'old-id-{version}.jar'
    with zipfile.ZipFile(jar,'w') as z:z.writestr('fabric.mod.json',json.dumps(metadata))
    with zipfile.ZipFile(jar) as z:assert z.namelist()==['fabric.mod.json']
    fixture[version]=jar
classpath={};clients={}
for version in VERSIONS:
    meta=json.loads((ROOT/f'work/metadata/{version}.json').read_text(encoding='utf-8-sig'))
    client=ROOT/f'work/clients/{version}.jar';assert sha(client,'sha1')==meta['downloads']['client']['sha1'];clients[version]=client
    extra=[]
    for lib in meta['libraries']:
        name=lib['name']
        if not ((len(name.split(':'))==3 and re.search(r'^com.mojang:(brigadier|jtracy):|^io.netty:|^org.lwjgl:lwjgl-freetype:',name)) or re.search(r'^org.lwjgl:lwjgl:.*:unsafe$',name)):continue
        artifact=lib['downloads']['artifact'];cache=Path.home()/'.gradle/caches/modules-2/files-2.1'/('/'.join(name.split(':')))
        choices=list(cache.rglob(Path(artifact['path']).name)) if cache.exists() else []
        choices += [ROOT/'work/smoke/libraries'/(name.replace(':','_')+'.jar')]
        valid=next((p for p in choices if p.is_file() and sha(p,'sha1')==artifact['sha1']),None)
        assert valid is not None,name
        extra.append(str(valid))
    classpath[version]=(ROOT/f'work/smoke/classpath-{version}.txt').read_text(encoding='utf-8-sig').strip()+';'+';'.join(extra)+';'+str(client)

def run(case):
    game,loader,old,include_new=case
    label=f'{game}-{loader}-old{old or "none"}-new{int(include_new)}'
    directory=REPORT/('run-'+label);mods=directory/'mods';mods.mkdir(parents=True,exist_ok=True)
    # 每例独立目录只包含该组合的两个受测包，旧 fixture 无业务类或入口。
    for p in mods.glob('*.jar'):p.unlink()
    jar=ROOT/f'Bootstrap/build/libs/CloudSkinLoader_Fabric-{INFO["release_version"]}-mc{game}.jar'
    if include_new:shutil.copyfile(jar,mods/jar.name)
    if old:shutil.copyfile(fixture[old],mods/fixture[old].name)
    log=REPORT/(label+'.log')
    command=[str(JAVA/'bin/java.exe'),'-Xverify:all','-Djava.awt.headless=true','-Duser.language=en','-Duser.country=US','-Dstdout.encoding=UTF-8','-Dstderr.encoding=UTF-8','-Dfabric.noGui=true',f'-Dfabric.gameJarPath={clients[game]}','-cp',str(CLASSES)+';'+loadercp(loader)+';'+classpath[game],'ConflictResolutionSmoke',game,str(directory)]
    with log.open('w',encoding='utf-8') as out:
        process=subprocess.run(command,cwd=directory,stdout=out,stderr=subprocess.STDOUT,timeout=90)
    text=log.read_text(encoding='utf-8',errors='replace')
    accepted=process.returncode==0 and 'FABRIC_RESOLUTION_ACCEPTED ' in text
    conflict=bool(old and include_new)
    # 任意非零退出不算成功：必须是 Loader 本身的负依赖诊断，且点名两个 ID。
    rejected=process.returncode!=0 and 'FABRIC_RESOLUTION_ACCEPTED ' not in text and bool(re.search(r'NEG_HARD_DEP\s+cloudskinloader-bootstrap\s+\S+\s+\{breaks\s+customskinloader-bootstrap\s+@\s+\[\*\]\}',text))
    passed=rejected if conflict else accepted and (('cloudskinloader-bootstrap@'+INFO['release_version']) in text if include_new else ('customskinloader-bootstrap@'+old) in text)
    row={'game':game,'loader':loader,'oldFixtureVersion':old,'includesNew':include_new,'expectedAccept':not conflict,'accepted':accepted,'rejected':rejected,'passed':bool(passed),'exitCode':process.returncode,'jarSha256':sha(jar) if include_new else None,'log':log.relative_to(ROOT).as_posix()}
    print(f'{label}: passed={passed} exit={process.returncode}',flush=True)
    return row
cases=[(g,l,None,True) for g in VERSIONS for l in LOADERS]+[(VERSIONS[0],l,o,False) for l in LOADERS for o in OLD]+[(g,l,o,True) for g in VERSIONS for l in LOADERS for o in OLD]
with ThreadPoolExecutor(max_workers=3) as pool:results=list(pool.map(run,cases))
summary={'release':INFO['release_version'],'total':len(results),'failures':sum(not r['passed'] for r in results),'errors':0,'skipped':0,'negativeCombinations':sum(not r['expectedAccept'] for r in results),'newOnlyControls':10,'fixtureOnlyControls':4,'loaders':LOADERS,'oldFixtureVersions':OLD,'minecraftMain':False,'results':results}
(REPORT/'conflict-matrix-results.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
assert summary['failures']==0,summary
print(f'FABRIC_CONFLICT_MATRIX_OK cases={len(results)} negatives={summary["negativeCombinations"]}')
