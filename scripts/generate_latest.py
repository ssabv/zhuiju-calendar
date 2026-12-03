#!/usr/bin/env python3
import argparse, hashlib, json, os, re, subprocess, sys
p=argparse.ArgumentParser(); p.add_argument('--apk',required=True); p.add_argument('--tag',required=True)
p.add_argument('--repo',required=True); p.add_argument('--changelog',default=''); p.add_argument('--out',default='site/latest.json')
a=p.parse_args()
if not os.path.isfile(a.apk) or os.path.getsize(a.apk)==0: sys.exit('APK missing or empty')
aapt=os.path.join(os.environ.get('ANDROID_HOME',''), 'build-tools/35.0.0/aapt')
out=subprocess.check_output([aapt,'dump','badging',a.apk],text=True)
def find(pat):
    m=re.search(pat,out); return m.group(1) if m else None
package=find(r"package: name='([^']+)'"); code=find(r"versionCode='(\d+)'"); version=find(r"versionName='([^']+)'")
sdk=find(r"sdkVersion:'(\d+)'")
if not all([package,code,version]): sys.exit('Cannot read APK version info')
if a.tag != 'v'+version: sys.exit(f'Tag {a.tag} does not match APK version {version}')
android={26:'8.0',27:'8.1',28:'9',29:'10',30:'11',31:'12',32:'12L',33:'13',34:'14',35:'15'}
from datetime import datetime,timezone
data={
 'version':version,'versionCode':int(code),
 'releaseDate':datetime.now(timezone.utc).isoformat().replace('+00:00','Z'),
 'changelog':a.changelog.strip() or f'追剧日历 {version}',
 'apkUrl':f'https://github.com/{a.repo}/releases/download/{a.tag}/app-release.apk',
 'apkSize':os.path.getsize(a.apk),'sha256':hashlib.sha256(open(a.apk,'rb').read()).hexdigest(),'packageName':package,
 'minSdk':int(sdk) if sdk else None,
 'minAndroidVersion':('Android '+android.get(int(sdk),sdk)) if sdk else None,
}
os.makedirs(os.path.dirname(a.out),exist_ok=True)
open(a.out,'w').write(json.dumps(data,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(data,ensure_ascii=False))
