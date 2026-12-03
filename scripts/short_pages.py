import json,os,urllib.request,urllib.error
token=os.environ['CF_TOKEN']; account=os.environ['CF_ACCOUNT']
def api(method,path,data=None):
    req=urllib.request.Request('https://api.cloudflare.com/client/v4'+path,method=method,
        data=json.dumps(data).encode() if data else None,
        headers={'Authorization':'Bearer '+token,'Content-Type':'application/json'})
    try: return json.load(urllib.request.urlopen(req))
    except urllib.error.HTTPError as e:
        body=e.read().decode(); print(method,path,e.code,body[:300]); return json.loads(body)
# remove custom domain + dns
print('remove domain',api('DELETE',f'/accounts/{account}/pages/projects/zhuiju-calendar/domains/zj.942695.xyz').get('success'))
zones=api('GET','/zones?name=942695.xyz')['result']; zone=zones[0]['id']
for r in api('GET',f'/zones/{zone}/dns_records?name=zj.942695.xyz')['result']:
    print('remove dns',api('DELETE',f"/zones/{zone}/dns_records/{r['id']}").get('success'))
for name in ['zjcal','zhuiju','zjrl','zjrili']:
    r=api('POST',f'/accounts/{account}/pages/projects',{'name':name,'production_branch':'main'})
    print('create',name,r.get('success'),(r.get('result') or {}).get('subdomain'))
    if r.get('success'):
        open('/tmp/project.txt','w').write(name); break
