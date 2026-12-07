const test = require('node:test');
const assert = require('node:assert/strict');
const { mergeTimestampedSettings: merge } = require('../netlify/functions/_sync-merge');
const field = 'youtubeSponsorBlockUrl', key = `g:${field}`;
const cats = 'youtubeSponsorCategoriesJson';
const ck = `p:adult:${cats}`;
const encode = (values) => JSON.stringify({ sponsorCategories: values });
test('new URL migrates and a legacy upload cannot remove or re-version it', () => {
    const old = {[field]:'https://sb.example.net', fieldUpdatedAt:{[key]:1}};
    const out = merge(old, {fieldUpdatedAt:{[key]:99}});
    assert.equal(out[field], old[field]); assert.equal(out.fieldUpdatedAt[key],1);
});
test('explicit disable wins, including exact timestamp tie', () => {
    const old = {[field]:'https://sb.example.net',fieldUpdatedAt:{[key]:10}};
    for (const version of [10,11]) {
        const out = merge(old, {[field]:'',fieldUpdatedAt:{[key]:version}});
        assert.equal(out[field],''); assert.equal(out.fieldUpdatedAt[key],version);
    }
    assert.equal(merge({[field]:'',fieldUpdatedAt:{[key]:10}}, old)[field],'');
});
test('Invidious and SponsorBlock URL versions are independent', () => {
    const old = {[field]:'https://sb.example.net',youtubeInstanceUrl:'https://iv.example.net',fieldUpdatedAt:{[key]:10,'g:youtubeInstanceUrl':20}};
    const out = merge(old, {[field]:'',youtubeInstanceUrl:'',fieldUpdatedAt:{[key]:11,'g:youtubeInstanceUrl':19}});
    assert.equal(out[field],''); assert.equal(out.youtubeInstanceUrl,old.youtubeInstanceUrl);
    assert.equal(out.fieldUpdatedAt[key],11); assert.equal(out.fieldUpdatedAt['g:youtubeInstanceUrl'],20);
});
test('category preferences are profile scoped and explicit empty wins', () => {
    const old = {profileSettingsById:{adult:{[cats]:encode(['sponsor','intro'])},other:{[cats]:encode(['sponsor'])}},fieldUpdatedAt:{[ck]:10,['p:other:'+cats]:7}};
    const incoming = {profileSettingsById:{adult:{[cats]:encode([])},other:{}},fieldUpdatedAt:{[ck]:11,['p:other:'+cats]:99}};
    const out = merge(old,incoming);
    assert.equal(out.profileSettingsById.adult[cats],encode([]));
    assert.equal(out.profileSettingsById.other[cats],encode(['sponsor']));
    assert.equal(out.fieldUpdatedAt[ck],11); assert.equal(out.fieldUpdatedAt['p:other:'+cats],7);
});
test('legacy or malformed profile preferences cannot overwrite valid categories', () => {
    const old = {profileSettingsById:{adult:{[cats]:encode(['intro'])}},fieldUpdatedAt:{[ck]:10}};
    for (const value of [undefined,encode(['bogus']),'not json']) {
        const incoming = {profileSettingsById:{adult: value === undefined ? {} : {[cats]:value}},fieldUpdatedAt:{[ck]:99}};
        const out = merge(old,incoming);
        assert.equal(out.profileSettingsById.adult[cats],encode(['intro'])); assert.equal(out.fieldUpdatedAt[ck],10);
    }
});

test('malformed or non-HTTPS origin cannot replace a valid URL', () => {
    const old = {[field]:'https://sb.example.net',fieldUpdatedAt:{[key]:10}};
    for (const url of ['http://sb.example.net','https://sb.example.net/api','https://user@sb.example.net','https://sb.example.net?x=1']) {
        const out = merge(old,{[field]:url,fieldUpdatedAt:{[key]:99}});
        assert.equal(out[field],old[field]); assert.equal(out.fieldUpdatedAt[key],10);
    }
});
