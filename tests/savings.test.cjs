'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const html = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/savings/dashboard.html'), 'utf8');
const js = html.split('<script>')[1].split('</script>')[0];
const storage = new Map();
const status = {};
const context = {
    assert, console, status,
    document: { getElementById: () => status },
    localStorage: {
        getItem: key => storage.get(key) ?? null,
        setItem: (key, value) => storage.set(key, value)
    }
};
vm.runInNewContext(js.split('for(let b of document.querySelectorAll')[0] + `
const check=(name,body)=>{body();console.log('PASS '+name)};
check('blank data, no seeded salary, assets, debts, target or subscriptions',()=>{
    applyBackup(fresh());
    for(const id of ['gross','net','fx','backpay','parentOld','card','billDec','lineBank','cryptoUSD','loan','insurance','invest','cryptoReturn','policyReference','targetWorth'])assert.equal(s[id],'');
    assert.ok(subs.every(item=>item.amount===''));
    assert.equal(cryptoTwdField(),'');
    assert.equal(simulate(s,subs,extras).end.worth,0);
    assert.equal(simulate(s,subs,extras).million,'');
});
check('filled data, zero override, monthly billing and optional salary start',()=>{
    const sample={...defaults,net:1500,fx:4,card:40,billDec:90,billMar:70,targetWorth:100};
    const x=simulate(sample,[],{'2026-12':0});
    assert.equal(x.records[0].income,0);
    assert.equal(x.records[0].card,0);
    assert.equal(x.records[3].bill,70);
    assert.equal(x.records[4].bill,0);
    assert.equal(x.records[4].card,40);
    assert.equal(simulate({...sample,salaryStart:'2026-12'},[],{}).records[0].income,6000);
});
check('persist and reload explicit zero and blank separately',()=>{
    applyBackup(fresh());
    s.lineBank=100;
    s.loan=0;
    s.card='';
    extras['2027-03']=0;
    saveSettings();
    applyBackup(fresh());
    loadSettings();
    assert.equal(s.lineBank,100);
    assert.equal(s.loan,0);
    assert.equal(s.card,'');
    assert.equal(extras['2027-03'],0);
    assert.ok(status.textContent.includes('儲存'));
});
check('legacy backup compatibility and invalid import rejection',()=>{
    const backup=decodeBackup({settings:{billRegular:120,net:'1500',fx:'4',parentChange:''},subs:[],extras:{}});
    assert.equal(backup.settings.billMar,120);
    assert.equal(backup.settings.net,1500);
    assert.equal(backup.settings.targetWorth,'');
    assert.throws(()=>decodeBackup({settings:{loan:-1},subs:[]}));
    assert.throws(()=>decodeBackup({settings:{parentChange:['2027-02']},subs:[]}));
    assert.equal(s.lineBank,100);
});
check('monthly subscriptions can be unbounded; dated modes require a date to charge',()=>{
    const oldSub={on:true,amount:11,mode:'monthly',month:'2026-12'};
    assert.equal(subCost('2026-12',[{...oldSub,month:''}]),11);
    assert.equal(subCost('2026-12',[{...oldSub,month:'',mode:'annual'}]),0);
});
`,context);
new vm.Script(js);
