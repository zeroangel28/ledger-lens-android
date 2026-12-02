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
    for(const id of ['gross','net','fx','backpay','parentOld','card','lineBank','cryptoUSD','loan','insurance','invest','cryptoReturn','policyReference'])assert.equal(s[id],'');
    assert.ok(subs.every(item=>item.amount===''));
    assert.equal(cryptoTwdField(),'');
    assert.equal(simulate(s,subs,extras).end.worth,0);
    assert.equal(simulate(s,subs,extras).initial.free,200000);
});
check('rolling four billing months and current-month projection across year boundary',()=>{
    assert.equal(billMonths('2026-12').join(','),'2026-12,2027-01,2027-02,2027-03');
    assert.equal(billMonths('2027-01').join(','),'2027-01,2027-02,2027-03,2027-04');
    const scenario={...defaults,net:1500,fx:4,card:40,salaryStart:'2026-12'};
    const bills={'2026-11':30,'2026-12':90,'2027-01':50,'2027-03':70};
    const x=simulate(scenario,[],{'2027-01':0},bills,'2026-12');
    assert.equal(x.records.length,48);
    assert.equal(x.records[0].m,'2026-12');
    assert.equal(x.records[0].income,6000);
    assert.equal(x.records[0].card,40);
    assert.equal(x.records[0].bill,90);
    assert.equal(x.records[0].expenses,130);
    assert.equal(x.records[1].bill,50);
    assert.equal(x.records[1].card,0);
    assert.equal(x.records[3].bill,70);
    assert.equal(x.records[4].bill,0);
    const january=simulate(scenario,[],{},bills,'2027-01');
    assert.equal(january.records[0].m,'2027-01');
    assert.equal(january.records[0].bill,50);
});
check('invest only after the six-month reserves and separate E.Sun target are funded',()=>{
    const inputs={...defaults,loan:12000,payment:1000,apr:0,insurance:300,lineBank:6000,postBank:1800,
        esunBank:200000,salaryStart:'2026-12',net:3000,fx:1,invest:500};
    const result=simulate(inputs,[],{}, {},'2026-12');
    assert.equal(result.initial.loan,6000);
    assert.equal(result.initial.post,1800);
    assert.equal(result.initial.free,200000);
    assert.equal(result.records[0].invest,500);
    assert.equal(simulate({...inputs,esunBank:190000},[],{}, {},'2026-12').records[0].invest,0);
    assert.equal(simulate({...inputs,insurance:''},[],{}, {},'2026-12').records[0].invest,0);
    assert.equal(simulate({...inputs,card:10000},[],{}, {},'2026-12').records[0].invest,0);
});
check('cost basis does not replace market value or gain assumptions',()=>{
    const inputs={...defaults,cryptoUSD:20,usdFx:30,cryptoPrincipal:100};
    const baseline=simulate(inputs,[],{}, {},'2026-12');
    const edited=simulate({...inputs,cryptoPrincipal:7000},[],{}, {},'2026-12');
    assert.equal(baseline.records[0].worth,600);
    assert.equal(edited.records[0].worth,600);
});
check('wallet estimate uses the selected source and converts USDT only once',()=>{
    const manual={...defaults,cryptoUSD:150,usdFx:30,cryptoPrincipal:77};
    const linked={...manual,cryptoSource:'wallet'};
    const snapshot={usdt:'42.5',partial:true,stale:false};
    assert.equal(cryptoTwd(manual,snapshot),4500);
    assert.equal(cryptoTwd(linked,snapshot),1275);
    assert.equal(cryptoTwd(linked,{usdt:'0'}),0);
    assert.equal(cryptoTwd(linked,null),null);
    assert.equal(cryptoTwd({...linked,usdFx:''},snapshot),null);
    assert.equal(simulate(linked,[],{}, {},'2026-12',snapshot).records[0].worth,1275);
    assert.equal(decodeBackup({settings:{cryptoSource:'wallet',cryptoUSD:150},subs:[]}).settings.cryptoSource,'wallet');
});
check('persist and reload explicit zero and blank separately',()=>{
    applyBackup(fresh());
    s.lineBank=100;
    s.loan=0;
    s.card='';
    extras['2027-03']=0;
    bills['2026-12']=40;
    bills['2027-06']=0;
    saveSettings();
    applyBackup(fresh());
    loadSettings();
    assert.equal(s.lineBank,100);
    assert.equal(s.loan,0);
    assert.equal(s.card,'');
    assert.equal(extras['2027-03'],0);
    assert.equal(bills['2026-12'],40);
    assert.equal(bills['2027-06'],0);
    assert.ok(status.textContent.includes('儲存'));
});
check('legacy backup compatibility and invalid import rejection',()=>{
    const backup=decodeBackup({settings:{billRegular:120,net:'1500',fx:'4',parentChange:''},subs:[],extras:{}});
    assert.equal(backup.bills['2027-03'],120);
    assert.equal(backup.settings.net,1500);
    assert.equal(backup.settings.targetWorth,undefined);
    assert.equal(decodeBackup({...backup,bills:{}}).bills['2027-03'],undefined);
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
