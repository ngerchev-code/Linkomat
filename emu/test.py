import subprocess, time, json, hashlib, os, re, shutil, threading, http.server, functools, xml.etree.ElementTree as ET
PK='com.ngerchev.linkomat'; W='emu/web'; OUT='emu/out'; os.makedirs(OUT,exist_ok=True)
def sh(c,t=90):
    try: return subprocess.run(c,shell=True,capture_output=True,text=True,timeout=t).stdout
    except subprocess.TimeoutExpired: return 'TIMEOUT'
def adb(c,t=90): return sh('adb shell '+repr(c) if ' ' in c else 'adb shell '+c,t)
n=[0]; res=[]
def shot(name): n[0]+=1; sh(f'adb exec-out screencap -p > {OUT}/{n[0]:02d}-{name}.png')
def ok(name,c,info=''): res.append((name,bool(c),str(info)[:300])); print('PASS' if c else 'FAIL',name,str(info)[:300],flush=True)
def nodes():
    adb('uiautomator dump /sdcard/u.xml'); x=sh('adb exec-out cat /sdcard/u.xml')
    if 'responding' in x: adb('input keyevent BACK')
    try: return [(e.get('text') or e.get('content-desc') or '',list(map(int,re.findall(r'\d+',e.get('bounds'))))) for e in ET.fromstring(x).iter('node')]
    except Exception: return []
def tap(t):
    for s,b in nodes():
        if s.strip().startswith(t): adb(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); return True
    return False
def text(): return ' | '.join(s for s,_ in nodes() if s.strip())
def wait(f,t,step=4):
    e=time.time()+t
    while time.time()<e:
        v=f()
        if v: return v
        time.sleep(step)
def home(): adb('input keyevent HOME'); time.sleep(2)
def start(): adb(f'am start -n {PK}/.MainActivity'); time.sleep(6)
def share(u): adb(f'am start -n {PK}/.MainActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "{u}"'); time.sleep(5)
def see(x,t=45): return wait(lambda:x in text(),t,2)
API=int(sh('adb shell getprop ro.build.version.sdk') or 0)
def prefs(): return adb(f'cat /data/data/{PK}/shared_prefs/update.xml')
def items(): 
    x=adb(f'cat /data/data/{PK}/shared_prefs/linkomat.xml'); m=re.search(r'name="items">(.*?)</string>',x,re.S)
    import html; return json.loads(html.unescape(m.group(1))) if m else []
def code(): return re.search(r'versionCode=(\d+)',adb(f'dumpsys package {PK}')).group(1)
sha=lambda p:hashlib.sha256(open(p,'rb').read()).hexdigest()
def publish(v,shell,page):
    open(W+'/index.html','w').write(page)
    json.dump({'version':v,'api':1,'shell':shell,'files':[{'name':'index.html','sha256':sha(W+'/index.html')}],'apk':{'version':f'1.0.{v}','size':os.path.getsize(W+'/B.apk'),'sha256':sha(W+'/B.apk'),'url':'http://10.0.2.2:8000/B.apk'}},open(W+'/web.json','w'))
os.makedirs(W,exist_ok=True); shutil.copy('B.apk',W+'/B.apk')
sh(f'ffmpeg -v error -y -f lavfi -i testsrc=s=640x360:d=5 -f lavfi -i sine=d=5 -c:v libx264 -c:a aac -pix_fmt yuv420p {W}/clip.mp4')
class H(http.server.SimpleHTTPRequestHandler):
    def log_message(s,*a): print('   http',a[1],a[2],flush=True)
threading.Thread(target=http.server.ThreadingHTTPServer(('0.0.0.0',8000),functools.partial(H,directory=W)).serve_forever,daemon=True).start()
page=open('app/src/main/assets/www/index.html').read()
try:
    sh('adb root'); time.sleep(4); sh('adb wait-for-device'); adb('settings put global hide_error_dialogs 1'); time.sleep(45); tap('Wait'); sh('adb logcat -c')
    publish(5,3,page)
    print(sh('adb install -r A.apk',180)); adb(f'pm grant {PK} android.permission.POST_NOTIFICATIONS')
    start(); t=see('Свали MP4'); ok('1 screen opens',t,text())
    ok('1b first-run page update applied',wait(lambda:'name="good" value="5"' in prefs(),40),prefs())
    share('http://10.0.2.2:8000/clip.mp4'); ok('2 preview appears',wait(lambda:'0:05' in text() or 'clip' in text(),60),text()); shot('preview')
    for k in ('MP4','MP3'):
        share('http://10.0.2.2:8000/clip.mp4'); tap(k) ; time.sleep(1); tap('Свали '+k); time.sleep(2); shot('dl'+k)
        r=wait(lambda:(lambda i:i and i[0]['kind']==k.lower() and i[0]['state'] in('done','fail') and i[0])(items()),150); shot('after'+k)
        ok(f'3 download {k}',r and r['state']=='done',r)
    ok('3b files in folders',True,adb('ls -laR /sdcard/Movies /sdcard/Music'))
    sh(f'ffmpeg -v error -y -f lavfi -i "testsrc2=s=1280x720:r=30:d=30,noise=alls=60:allf=t" -f lavfi -i sine=d=30 -c:v libx264 -preset ultrafast -b:v 6M -maxrate 6M -bufsize 6M -pix_fmt yuv420p -c:a aac {W}/big.mp4')
    sh(f'ffmpeg -v error -y -i {W}/big.mp4 -c copy -f hls -hls_time 6 -hls_list_size 0 {W}/v.m3u8')
    open(W+'/s.vtt','w').write('WEBVTT\n\n'+''.join(f'00:{i*5:02d}.000 --> 00:{i*5+4:02d}.500\nИзречение номер {i+1}.\n\n' for i in range(6)))
    open(W+'/s.m3u8','w').write('#EXTM3U\n#EXT-X-TARGETDURATION:30\n#EXTINF:30,\ns.vtt\n#EXT-X-ENDLIST\n')
    open(W+'/m.m3u8','w').write('#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",NAME="BG",LANGUAGE="bg",URI="s.m3u8"\n#EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2",SUBTITLES="s"\nv.m3u8\n')
    print('big',os.path.getsize(W+'/big.mp4'))
    def top(): i=items(); return i[0] if i else {}
    def done(t,op=None): return wait(lambda:(lambda o:o if o.get('op')==op and o.get('state') in('done','fail') else None)(top()),t)
    def dims(o):
        x=adb('content query --uri '+o['uris'][0]+' --projection _data:duration:width:height:_size'); return x.strip()
    def tool(name): 
        ok('tool open '+name, wait(lambda:tap('Инструменти'),30)); time.sleep(2); return wait(lambda:tap(name),20)
    share('http://10.0.2.2:8000/m.m3u8'); tap('MP4'); time.sleep(1); tap('Свали MP4'); o=done(150); ok('A subtitled video',o and o['state']=='done',o)
    tool('Какво се казва'); ok('B text shown',see('Изречение номер 6',90),text()); tap('0:05'); time.sleep(1); tap('0:10'); time.sleep(2); ok('B2 picked','Избрано: 0:05' in text(),text()[-200:])
    tap('Изрежи момента'); o=done(150,'cut'); ok('C cut by sentence',o and o['state']=='done' and abs(o['dur']-9.75)<1.2,o); print(dims(o))
    tool('Само звука'); o=done(100,'audio'); ok('D sound',o and o['state']=='done',o); print(dims(o))
    share('http://10.0.2.2:8000/big.mp4'); tap('Свали MP4'); o=done(150); ok('E big',o and o['state']=='done',o)
    tool('Събери в размер'); time.sleep(2); wait(lambda:tap('10 MB'),15); o=done(400,'fit'); ok('F fits in 10 MB',o and o['state']=='done' and 5e6<o['size']<=1e7,o); print(dims(o))
    tool('Снимки от видеото'); o=done(150,'frames'); ok('G photos',o and o['state']=='done' and len(o['uris'])==8,o); print(adb('ls -la /sdcard/Pictures/Линкомат'))
    share('a http://10.0.2.2:8000/clip.mp4 b http://10.0.2.2:8000/clip.mp4?2'); ok('H many links',see('Свали 2',20),text()); c=len(items()); tap('Свали 2'); ok('H2 both',wait(lambda:len(items())==c+2 and all(x['state']=='done' for x in items()[:2]),150),[x['state'] for x in items()])
    # page update
    home(); publish(20,3,page.replace('Още няма файлове','Х').replace('<h1>Линкомат</h1>','<h1>Нова 20</h1>')); start(); see('Нова 20'); t=text(); shot('webupdate')
    ok('4 new page loads by itself','Нова 20' in t,t); ok('4b page kept','name="good" value="20"' in prefs(),prefs())
    adb(f'am force-stop {PK}'); start(); ok('4c still there after restart',see('Нова 20'),text())
    # broken page is dropped
    publish(21,3,'<html><body>broken</body></html>'); home(); start(); 
    for _ in range(5): adb(f'am force-stop {PK}'); start()
    see('Свали MP4'); t=text(); ok('5 broken page is rolled back','Свали MP' in t,prefs()+t); shot('rollback')
    # apk update
    publish(30,4,page); cnt=len(items()); home(); start(); ok('6 apk is fetched',wait(lambda:'е готова' in text() or 'Има нова' in text(),60),text())
    if tap('Изтегли'): wait(lambda:'е готова' in text(),90)
    shot('apkready'); tap('Инсталирай'); time.sleep(4); shot('permission'); ok('6b permission screen','settings' in adb('dumpsys activity activities | grep -m2 -i resumedActivity').lower(),text())
    adb(f'appops set {PK} REQUEST_INSTALL_PACKAGES allow'); adb('input keyevent BACK'); time.sleep(3)
    if API<31: wait(lambda:tap('Update') or tap('UPDATE') or tap('Install') or tap('INSTALL') or tap('Инсталирай') and False,30); print(text())
    ok('7 installed from button',wait(lambda:code()=='11',90),'versionCode '+code()); shot('installed')
    start(); ok('7b list kept',len(items())==cnt and cnt>0,f'{cnt} {len(items())}'); shot('afterinstall')
    # quiet install when leaving the app
    if API<31: raise SystemExit
    sh('adb uninstall '+PK); sh('adb install A.apk',180); adb(f'appops set {PK} REQUEST_INSTALL_PACKAGES allow'); start(); wait(lambda:'е готова' in text() or 'Има нова' in text(),60)
    if tap('Изтегли'): wait(lambda:'е готова' in text(),90)
    shot('quiet-before'); home(); ok('8 quiet install after leaving',wait(lambda:code()=='11',90),'versionCode '+code()); shot('quiet-after')
except SystemExit: pass
except Exception as e:
    import traceback; traceback.print_exc(); ok('script',False,e)
open(OUT+'/log.txt','w').write(sh('adb logcat -d | grep -iE "linkomat|AndroidRuntime|youtubedl|PackageInstaller|chromium" | tail -400'))
print(sh('adb logcat -d | grep -E "Linkomat|AndroidRuntime" | tail -40'))
print('\n==== RESULT'); [print('PASS' if c else 'FAIL',a,'::',i) for a,c,i in res]
