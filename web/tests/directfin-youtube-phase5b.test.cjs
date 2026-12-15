const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const {load}=require('./load.cjs');
const transport=load('lib/youtube/directfinTransport.ts');
const {directfinOwner,directfinStorageKey,decodeDirectfinPreference,saveDirectfinPreference}=load('lib/youtube/directfinConfig.ts',{'./directfinTransport':transport});
const plain=x=>JSON.parse(JSON.stringify(x));
const adult={id:'adult',createdAt:10},other={id:'other',createdAt:20},kids={id:'kid',isKidsProfile:true,allowKidsYoutube:true};
const connection={origin:'https://directfin.example.test',key:'dfiv.'+'a'.repeat(32)+'.'+'b'.repeat(64),revision:'12345678-1234-1234-1234-123456789abc'};
const pref={backend:'directfin',connection};
test('existing standalone installations default to Invidious; invalid or disconnected Directfin never falls back',()=>{
  assert.deepEqual(plain(decodeDirectfinPreference(null)),{backend:'invidious'});
  for(const raw of ['invalid','{}',JSON.stringify({backend:'directfin',connection:{...connection,key:'bad'}}),JSON.stringify({backend:'directfin',connection:{...connection,origin:'http://example.test'}}),JSON.stringify({backend:'directfin',connection:null})])assert.deepEqual(plain(decodeDirectfinPreference(raw)),{backend:'directfin',connection:null});
  assert.deepEqual(plain(decodeDirectfinPreference(JSON.stringify(pref))),pref);
});
test('device preferences are isolated by account and profile including guest scope',()=>{
  const map=new Map(),storage={setItem:(k,v)=>map.set(k,v)};
  saveDirectfinPreference(storage,'account1',adult,pref);
  for(const [account,id] of [['account2','adult'],['account1','other'],[undefined,'adult']])assert.equal(map.has(directfinStorageKey(account,id)),false);
  assert.deepEqual(plain(decodeDirectfinPreference(map.get(directfinStorageKey('account1','adult')))),pref);
  saveDirectfinPreference(storage,'account1',adult,{backend:'directfin',connection:null});
  assert.ok(!map.get(directfinStorageKey('account1','adult')).includes(connection.key));
  saveDirectfinPreference(storage,'account1',adult,{backend:'invidious'});
  assert.deepEqual(plain(decodeDirectfinPreference(map.get(directfinStorageKey('account1','adult')))),{backend:'invidious'});
});
test('kids require explicit permission, inherit the oldest adult only and cannot write credentials',()=>{
  assert.equal(directfinOwner(kids,[other,kids,adult]),adult.id);
  assert.equal(directfinOwner({...kids,allowKidsYoutube:false},[adult]),undefined);
  assert.equal(directfinOwner(kids,[kids]),undefined);
  assert.equal(directfinOwner(other,[adult,other]),other.id);
  assert.throws(()=>saveDirectfinPreference({setItem(){throw Error('unexpected write');}},'account1',kids,pref),/Adult profile required/);
});
test('saving invalid connection is rejected before persistence',()=>{
  assert.throws(()=>saveDirectfinPreference({setItem(){throw Error('unexpected write');}},'account1',adult,{backend:'directfin',connection:{...connection,key:'invalid'}}),/Invalid Directfin connection/);
});
const read=p=>fs.readFileSync(path.join(__dirname,'..',p),'utf8');
test('Directfin search is separate from standalone playback and uses cancellable authenticated thumbnail requests',()=>{
  const s=read('components/youtube/DirectfinSearch.tsx');
  assert.match(s,/client\.search\(query,page,controller\.signal\)/);
  assert.match(s,/client\.thumbnail\(id,controller\.signal\)/);
  assert.match(s,/URL\.revokeObjectURL\(objectUrl\)/);
  assert.match(s,/client\.videoMetadata\(video\.id,controller\.signal\)/);
  assert.doesNotMatch(s,/YoutubeWebPlayer|InvidiousYoutubeProvider|saveYoutubeCheckpoint|localStorage|<video\b/);
  assert.match(s,/<DirectfinPlayer/);
  for(const file of ['components/youtube/YoutubeScreen.tsx','components/search/GlobalYoutubeResults.tsx'])assert.match(read(file),/directfin\.preference\.backend==='directfin'/);
  assert.match(read('components/search/GlobalYoutubeResults.tsx'),/!canUseGlobalYoutubeSearch\(activeProfile\)/);
});
test('navigation order and settings keep reusable keys out of URL, cloud sync and rendered form defaults',()=>{
  const s=read('components/shell/TopNav.tsx');assert.ok(s.indexOf('id: "tv"')<s.indexOf('id: "youtube"')&&s.indexOf('id: "youtube"')<s.indexOf('id: "music"'));
  const settings=read('components/settings/sections/YoutubeInstances.tsx');assert.match(settings,/await candidate\.testConnection\(controller\.signal\)/);assert.match(settings,/type="password"/);assert.doesNotMatch(settings,/connection\?\.key|connection\.key/);
  const config=read('lib/youtube/directfinConfig.ts');assert.doesNotMatch(config,/mutateCloudPayload|pullRawPayload|fetch\(/);
});
