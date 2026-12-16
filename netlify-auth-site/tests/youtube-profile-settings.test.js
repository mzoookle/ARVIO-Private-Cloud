const test=require("node:test"), assert=require("node:assert/strict");
const {changes,view}=require("../netlify/functions/_youtube-settings");
const {mergeAccountFields}=require("../netlify/functions/_sync-merge");
const key="dfiv."+"a".repeat(32)+"."+"b".repeat(64);
const saved=changes({},false,{backend:"directfin",origin:"https://api.example.invalid",key});
const off=changes(saved,false,{backend:"invidious"});
const stamp="p:a:youtubeConnectionJson";
const root=(data,ts,kids=false)=>({profiles:[{id:"a",isKidsProfile:kids}],profileSettingsById:{a:data},fieldUpdatedAt:{[stamp]:ts}});
test("portal never returns key and cannot redirect it or edit child connection",()=>{
  const masked=view(saved,false);
  assert.equal(masked.configured,true);
  assert.ok(!JSON.stringify(masked).includes(key));
  assert.throws(()=>changes(saved,false,{...masked,origin:"https://another.example.invalid"}));
  assert.throws(()=>changes({},true,{...masked,key}));
  assert.throws(()=>changes({},false,{...masked,key,origin:"http://example.invalid"}));
  assert.deepEqual(changes(saved,false,masked),{});
  assert.deepEqual(JSON.parse(off.youtubeConnectionJson),{backend:"invidious"});
});
test("stale imports, old clients, invalid data and child profiles",()=>{
  const merge=(a,b)=>mergeAccountFields(a,b);
  for(const other of [root({},50),root(off,1),root({youtubeConnectionJson:"{}"},80)]){
    const result=merge(root(saved,1),other);
    assert.equal(result.profileSettingsById.a.youtubeConnectionJson,saved.youtubeConnectionJson);
    assert.equal(result.fieldUpdatedAt[stamp],1);
  }
  assert.deepEqual(merge(root(saved,1),root(off,3)).profileSettingsById.a,off);
  assert.deepEqual(merge(root(off,3),root(saved,1)).profileSettingsById.a,off);
  assert.deepEqual(merge(root(saved,1),root(saved,5,true)).profileSettingsById.a,{});
});
