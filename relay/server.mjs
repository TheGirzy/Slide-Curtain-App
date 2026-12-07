import http from 'node:http';
import fs from 'node:fs';
import { randomBytes, createHash, timingSafeEqual } from 'node:crypto';
import { URLSearchParams } from 'node:url';

const random = () => randomBytes(32).toString('base64url');
const hash = value => createHash('sha256').update(String(value ?? '')).digest();
const equal = (a,b) => timingSafeEqual(hash(a), hash(b));
const configPath = process.env.SLIDE_CONFIG || 'slide-private.json';
if (process.argv[2] === 'init') {
  const project = process.argv[3];
  if (!project || !/^[a-z][a-z0-9-]+$/.test(project)) throw Error('Supply the Google project ID');
  fs.writeFileSync(configPath, JSON.stringify({project, clientId:'slide-home', clientSecret:random(),
    ownerPassword:random(), phoneKeys:[random(),random()]}, null, 2), {flag:'wx',mode:0o600});
  console.log('Private configuration created');
  process.exit(0);
}
const cfg = JSON.parse(fs.readFileSync(configPath));
const statePath = configPath + '.state';
const state = fs.existsSync(statePath) ? JSON.parse(fs.readFileSync(statePath)) : {devices:{}, tokens:{}};
const save = () => {
  fs.writeFileSync(statePath + '.tmp', JSON.stringify(state), {mode:0o600});
  fs.renameSync(statePath + '.tmp', statePath);
};
const phones = new Map(), pending = new Map(), requests = new Map(), codes = new Map();
const now = Date.now;
const redirect = 'https://oauth-redirect.googleusercontent.com/r/' + cfg.project;
const json = (res, status, data) => {
  res.writeHead(status, {'Content-Type':'application/json','Cache-Control':'no-store'});
  res.end(JSON.stringify(data));
};
function issue(type, ttl) {
  const token = random();
  state.tokens[hash(token).toString('hex')] = {type, until:now()+ttl};
  return token;
}
function valid(token, type) {
  const record = state.tokens[hash(token).toString('hex')];
  return record?.type === type && record.until > now();
}
function snapshot(id) {
  const phone = [...phones.values()].filter(p => p.seen + 12000 > now() && p.devices.has(id))
    .sort((a,b) => b.seen-a.seen)[0];
  return phone ? {online:true, openPercent:phone.devices.get(id)} : {online:false};
}
function command(id, action) {
  if (!snapshot(id).online) return Promise.resolve('deviceOffline');
  if ([...pending.values()].some(j => j.device === id)) return Promise.resolve('deviceBusy');
  return new Promise(resolve => {
    const key = random();
    const job = {key, device:id, ...action, until:now()+6500, owner:null, finish(error) {
      clearTimeout(timer);
      pending.delete(key);
      resolve(error);
    }};
    const timer = setTimeout(() => job.finish('deviceOffline'),6500);
    pending.set(key,job);
  });
}
async function fulfill(body) {
  const {requestId,inputs} = body;
  const {intent,payload} = inputs[0];
  if (intent.endsWith('.SYNC')) return {requestId,payload:{agentUserId:'household',devices:
    Object.entries(state.devices).map(([id,name]) => ({id,type:'action.devices.types.CURTAIN',
      traits:['action.devices.traits.OpenClose'],name:{name},willReportState:false,
      attributes:{discreteOnlyOpenClose:false}}))}};
  if (intent.endsWith('.QUERY')) return {requestId,payload:{devices:Object.fromEntries(
    payload.devices.map(({id}) => [id,snapshot(id)]))}};
  if (intent.endsWith('.DISCONNECT')) { state.tokens={}; save(); return {}; }
  if (!intent.endsWith('.EXECUTE')) throw Error('Unknown intent');
  const results = await Promise.all(payload.commands.flatMap(group => group.devices.map(async ({id}) => {
    let error;
    for (const step of group.execution) {
      const percent = step.params?.openPercent;
      if (step.command === 'action.devices.commands.OpenClose' && Number.isInteger(percent) && percent>=0 && percent<=100)
        error = await command(id,{percent});
      else if (step.command === 'action.devices.commands.StopOpenClose') error = await command(id,{stop:true});
      else error = 'functionNotSupported';
      if (error) break;
    }
    return error ? {ids:[id],status:'ERROR',errorCode:error} : {ids:[id],status:'SUCCESS'};
  })));
  return {requestId,payload:{commands:results}};
}
const server = http.createServer(async (req,res) => {
  try {
    const url = new URL(req.url,'http://localhost');
    let body = '';
    for await (const chunk of req) {
      if (body.length + chunk.length > 65536) return json(res,413,{});
      body += chunk;
    }
    const form = new URLSearchParams(body);
    if (url.pathname === '/authorize') {
      const params = url.searchParams;
      if (params.get('client_id') !== cfg.clientId || params.get('redirect_uri') !== redirect ||
          params.get('response_type') !== 'code' || !params.get('state')) return json(res,400,{});
      if (req.method === 'GET') {
        res.writeHead(200,{'Content-Type':'text/html; charset=utf-8','Cache-Control':'no-store',
          'Content-Security-Policy':"default-src 'none'; form-action 'self'; frame-ancestors 'none'"});
        return res.end('<title>Slide Local</title><h1>Link household curtains</h1><form method="post"><label>Household password <input type="password" name="password" required></label><button>Link Google Home</button></form>');
      }
      if (req.method !== 'POST' || !equal(form.get('password'),cfg.ownerPassword)) return json(res,403,{});
      const code=random();
      codes.set(code,now()+120000);
      const target=new URL(redirect);
      target.search=new URLSearchParams({code,state:params.get('state')}).toString();
      res.writeHead(302,{Location:target.href,'Cache-Control':'no-store'}); return res.end();
    }
    if (req.method !== 'POST') return json(res,405,{});
    if (url.pathname === '/token') {
      if (!equal(form.get('client_secret'),cfg.clientSecret) || form.get('client_id')!==cfg.clientId)
        return json(res,401,{error:'invalid_client'});
      const initial=form.get('grant_type') === 'authorization_code';
      if (initial ? !(codes.get(form.get('code')) > now() && form.get('redirect_uri')===redirect) :
        !(form.get('grant_type')==='refresh_token' && valid(form.get('refresh_token'),'refresh')))
        return json(res,400,{error:'invalid_grant'});
      const out={token_type:'Bearer',expires_in:3600,access_token:issue('access',3600000)};
      if (initial) { codes.delete(form.get('code')); out.refresh_token=issue('refresh',3650*86400000); }
      save(); return json(res,200,out);
    }
    const bearer = /^Bearer (.+)$/i.exec(req.headers.authorization || '')?.[1];
    if (url.pathname === '/home') {
      if (!valid(bearer,'access')) return json(res,401,{});
      const data=JSON.parse(body);
      if (data.inputs?.[0]?.intent==='action.devices.EXECUTE') {
        if (!data.requestId) return json(res,400,{});
        if (!requests.has(data.requestId)) requests.set(data.requestId,{result:fulfill(data),until:now()+120000});
        return json(res,200,await requests.get(data.requestId).result);
      }
      return json(res,200,await fulfill(data));
    }
    const phone=cfg.phoneKeys.findIndex(key => equal(key,bearer));
    if (phone<0) return json(res,401,{});
    const data=JSON.parse(body);
    if (url.pathname === '/phone/poll') {
      const devices = new Map();
      for (const d of data.devices) {
        if (!/^[a-zA-Z0-9_-]{1,100}$/.test(d.id) || !Number.isInteger(d.percent) ||
            d.percent<0 || d.percent>100 || typeof d.name!=='string') continue;
        devices.set(d.id,d.percent);
        if (!Object.hasOwn(state.devices,d.id)) {
          Object.defineProperty(state.devices,d.id,{value:d.name.slice(0,100),enumerable:true}); save();
        }
      }
      phones.set(phone,{devices,seen:now()});
      const job=[...pending.values()].find(j => j.owner===null && devices.has(j.device) && j.until>now()+300);
      if (!job) return json(res,200,{});
      job.owner=phone;
      return json(res,200,{key:job.key,device:job.device,stop:job.stop,percent:job.percent,ttl:job.until-now()});
    }
    if (url.pathname === '/phone/ack') {
      const job=pending.get(data.key);
      if (job?.owner===phone) job.finish(data.ok===true ? null : 'deviceOffline');
      return json(res,200,{});
    }
    return json(res,404,{});
  } catch { if (!res.headersSent) json(res,400,{error:'Invalid request'}); }
});
setInterval(() => {
  for (const [k,v] of requests) if (v.until<now()) requests.delete(k);
  for (const [k,v] of codes) if (v<now()) codes.delete(k);
  for (const [k,v] of Object.entries(state.tokens)) if (v.until<now()) delete state.tokens[k];
},60000).unref();
server.listen(Number(process.env.PORT || 8788),'127.0.0.1');
