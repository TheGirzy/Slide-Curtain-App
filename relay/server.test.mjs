import test from 'node:test';
import assert from 'node:assert/strict';
import {spawn,execFileSync} from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {setTimeout as wait} from 'node:timers/promises';

test('links a household and routes a command exactly once through either phone',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'slide-test-'));
  const server=fileURLToPath(new URL('./server.mjs',import.meta.url));
  const env={...process.env,PORT:'18788',SLIDE_CONFIG:path.join(dir,'private.json')};
  execFileSync(process.execPath,[server,'init','slide-test'],{env});
  const c=JSON.parse(fs.readFileSync(env.SLIDE_CONFIG));
  const child=spawn(process.execPath,[server],{env});
  t.after(async()=>{child.kill(); await new Promise(resolve=>child.once('close',resolve));fs.rmSync(dir,{recursive:true,force:true});});
  const url='http://127.0.0.1:18788';
  for(let i=0;i<50;i++){try{await fetch(url);break;}catch{await wait(50);}}
  const redir='https://oauth-redirect.googleusercontent.com/r/slide-test';
  const params=new URLSearchParams({client_id:c.clientId,response_type:'code',redirect_uri:redir,state:'abc'});
  const auth=await fetch(url+'/authorize?'+params,{method:'POST',redirect:'manual',body:new URLSearchParams({password:c.ownerPassword})});
  assert.equal(auth.status,302);
  const grant={client_id:c.clientId,client_secret:c.clientSecret,redirect_uri:redir,grant_type:'authorization_code',
    code:new URL(auth.headers.get('location')).searchParams.get('code')};
  const token=async g=>fetch(url+'/token',{method:'POST',body:new URLSearchParams(g)});
  const credentials=await (await token(grant)).json();
  assert.ok(credentials.access_token);
  assert.equal((await token(grant)).status,400);
  const refresh=await (await token({...grant,grant_type:'refresh_token',refresh_token:credentials.refresh_token})).json();
  const post=async(route,key,data)=>{const r=await fetch(url+route,{method:'POST',headers:{Authorization:'Bearer '+key},body:JSON.stringify(data)});assert.equal(r.status,200);return r.json();};
  const dev={id:'slide_motor',name:'Bedroom',percent:35};
  const poll=(index,devices)=>post('/phone/poll',c.phoneKeys[index],{devices});
  const home=(intent,payload,requestId=intent)=>post('/home',refresh.access_token,{requestId,inputs:[{intent:'action.devices.'+intent,payload}]});
  await poll(0,[dev]); await poll(1,[dev]);
  assert.equal((await home('SYNC')).payload.devices.length,1);
  assert.equal((await home('QUERY',{devices:[dev]})).payload.devices[dev.id].openPercent,35);
  await poll(0,[]);
  const group={devices:[dev],execution:[{command:'action.devices.commands.OpenClose',params:{openPercent:75}}]};
  const result=home('EXECUTE',{commands:[group]},'cmd1');
  let job;
  for(let i=0;i<20;i++){job=await poll(1,[dev]);if(job.key) break;await wait(20);}
  assert.equal(job.percent,75);
  assert.equal((await poll(0,[dev])).key,undefined);
  await post('/phone/ack',c.phoneKeys[1],{key:job.key,ok:true});
  assert.equal((await result).payload.commands[0].status,'SUCCESS');
  assert.equal((await home('EXECUTE',{commands:[group]},'cmd1')).payload.commands[0].status,'SUCCESS');
  assert.equal((await poll(0,[dev])).key,undefined);
  const expired=await home('EXECUTE',{commands:[group]},'expired');
  assert.equal(expired.payload.commands[0].status,'ERROR');
  assert.equal((await poll(0,[dev])).key,undefined);
  await poll(0,[]);await poll(1,[]);
  assert.equal((await home('QUERY',{devices:[dev]})).payload.devices[dev.id].online,false);
});
