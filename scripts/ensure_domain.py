import json,os,urllib.request,urllib.error
token=os.environ['CF_TOKEN']; account=os.environ['CF_ACCOUNT']
domain='zj.942695.xyz'; zone_name='942695.xyz'; target='zhuiju-calendar-evf.pages.dev'
def api(method,path,data=None):
    req=urllib.request.Request('https://api.cloudflare.com/client/v4'+path,method=method,
        data=json.dumps(data).encode() if data else None,
        headers={'Authorization':'Bearer '+token,'Content-Type':'application/json'})
    try:
        return json.load(urllib.request.urlopen(req))
    except urllib.error.HTTPError as e:
        body=e.read().decode(); print(method,path,e.code,body[:500]); return json.loads(body)
zones=api('GET',f'/zones?name={zone_name}')['result']
zone=zones[0]['id']
records=api('GET',f'/zones/{zone}/dns_records?name={domain}')['result']
payload={'type':'CNAME','name':domain,'content':target,'proxied':True,'ttl':1}
if records:
    print('dns update',api('PUT',f"/zones/{zone}/dns_records/{records[0]['id']}",payload).get('success'))
else:
    print('dns create',api('POST',f'/zones/{zone}/dns_records',payload).get('success'))
print('pages domain',api('POST',f'/accounts/{account}/pages/projects/zhuiju-calendar/domains',{'name':domain}))
