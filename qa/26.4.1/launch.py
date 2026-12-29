"""Launch the real release JAR and an isolated QA fixture using official client metadata."""
import hashlib, json, os, pathlib, shutil, subprocess, sys, urllib.request, concurrent.futures
P=pathlib.Path(__file__).parent.resolve()
ROOT=P.parent.parent
CACHE=P/'cache'
MC='26.4.1'
LOADER='0.20.1'
API_URL='https://cdn.modrinth.com/data/P7dR8mSH/versions/PBs6hru1/fabric-api-0.170.1%2B26.4.1.jar'
API_SHA='d78a69488620b6a8b3cd890c750adc2ebd03b312'
VOICE_URL='https://cdn.modrinth.com/data/9eGKb6K1/versions/yAnufIxa/voicechat-fabric-2.6.28%2B26.4.1.jar'
VOICE_SHA='5cd12670eb83a6996b352f65e3cb26a3a63cd48c'

def read(url):return urllib.request.urlopen(url,timeout=60).read()
def fetch(p,url,sha=None):
    if p.exists() and (sha is None or hashlib.sha1(p.read_bytes()).hexdigest()==sha):return p
    p.parent.mkdir(parents=True,exist_ok=True)
    data=read(url)
    if sha:assert hashlib.sha1(data).hexdigest()==sha,(p,sha)
    p.write_bytes(data);return p
def get(url):return json.loads(read(url))
manifest=get('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json')
entry=next(v for v in manifest['versions'] if v['id']==MC)
meta=json.loads(fetch(CACHE/'version.json',entry['url'],entry['sha1']).read_bytes())
profile=get(f'https://meta.fabricmc.net/v2/versions/loader/{MC}/{LOADER}/profile/json')
def allowed(l):
    if any(x in l['name'] for x in ('linux-aarch','linux-arm','linux-riscv','linux-x86_32')):return False
    r=l.get('rules')
    if not r:return True
    b=False
    for a in r:
        osrule=a.get('os',{})
        if not osrule or osrule.get('name','linux')=='linux':b=a['action']=='allow'
    return b
jobs=[]
for l in meta['libraries']:
    if not allowed(l):continue
    for a in [l['downloads'].get('artifact')]+[a for k,a in l['downloads'].get('classifiers',{}).items() if k=='natives-linux']:
        if a:jobs.append((CACHE/'libs'/a['path'],a['url'],a.get('sha1')))
client=meta['downloads']['client'];jobs.append((CACHE/'client.jar',client['url'],client['sha1']))
for l in profile['libraries']:
    group,name,ver,*cl=l['name'].split(':')
    path=f"{group.replace('.','/')}/{name}/{ver}/{name}-{ver}"+('-'+cl[0] if cl else '')+'.jar'
    jobs.append((CACHE/'libs'/path,l['url']+path,l.get('sha1')))
with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
    cp=list(pool.map(lambda j:fetch(*j),jobs))
a=meta['assetIndex'];index=fetch(CACHE/'assets/indexes'/f"{a['id']}.json",a['url'],a['sha1'])
# Only non-audio UI/font assets; the fixture contributes its own synthetic sine signal.
objects=json.loads(index.read_bytes())['objects']
objects={x['hash']:x for k,x in objects.items() if any(z in k for z in ('/font/','/icons/','/lang/en_us','/texts/','/textures/gui/')) and not k.endswith('.ogg')}
def asset(x):
    h=x['hash'];return fetch(CACHE/'assets/objects'/h[:2]/h,'https://resources.download.minecraft.net/'+h[:2]+'/'+h,h)
with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:list(pool.map(asset,objects.values()))
api=fetch(CACHE/'fabric-api.jar',API_URL,API_SHA)
voice=None
if len(sys.argv)>1 and sys.argv[1]=='voice':voice=fetch(CACHE/'voicechat.jar',VOICE_URL,VOICE_SHA)
run=P/('run-voice' if voice else 'run-no-voice')
if run.exists():shutil.rmtree(run)
(run/'mods').mkdir(parents=True)
release=ROOT/'versions/26.4.1/build/libs/video-clips-1.2.1-mc26.4.1.jar'
qa=ROOT/'versions/26.4.1/build/qa/video-clips-qa.jar'
for p in (release,qa,api,voice):
    if p:shutil.copyfile(p,run/'mods'/p.name)
(run/'options.txt').write_text('onboardAccessibility:false\npauseOnLostFocus:false\nlang:en_us\nrenderDistance:2\nsimulationDistance:5\nmaxFps:60\nguiScale:2\nsoundCategory_music:0.0\nsoundCategory_master:1.0\n')
java=pathlib.Path(os.environ['JAVA_HOME'])/'bin/java'
cmd=[str(java),'-Xms256M','-Xmx2500M','--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow',
     '-Dminecraft.launcher.brand=qa','-Dminecraft.launcher.version=1','-cp',os.pathsep.join(map(str,cp)),profile['mainClass'],
     '--username','ClipQA','--version',MC,'--gameDir',str(run),'--assetsDir',str(CACHE/'assets'),'--assetIndex',a['id'],
     '--uuid','8c3b9945d52d44b5bf4a1db028d1d383','--accessToken','0','--versionType','release','--width','960','--height','540',
     '--graphicsBackend','opengl']
print('QA launching',release.name,'with voicechat',bool(voice),flush=True)
subprocess.run(cmd,cwd=run,check=True,timeout=300)
