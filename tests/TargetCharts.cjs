const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const html = fs.readFileSync(require('node:path').join(__dirname,'../src/report.html'),'utf8');
const script = html.match(/<script>([\s\S]*?)<\/script>/)[1];
function scenario(n,profile,mean,fight='raid') {
  return {scenario:fight+'.'+n+'T',targets:String(n),id:fight+n+profile,
    character:'Guardian',profileId:profile,build:profile,
    actors:[{name:'Main',values:{dps:{mean}}},{name:'Copy',values:{dps:{mean:mean*1.1}}}]};
}
function render(scenarios, targetChart) {
  const elements = {}, get = id => elements[id] ??= {};
  get('data').textContent = JSON.stringify({scenarios,targetChart,id:'20261221-123456',name:'Demo',metrics:['dps','prioritydps']});
  const context = {ResizeObserver:class {observe(){}}, document:{getElementById:get,querySelectorAll:()=>[]}};
  const groups = vm.runInNewContext(script+'\ncharts', context);
  return {groups, mountChart:context.mountChart, chartRows:context.chartRows, html:get('results').innerHTML};
}
const input = [scenario(10,'p1',300), scenario(2,'p1',150),scenario(2,'p2',180),
  scenario(10,'p2',270),scenario(1,'p1',90,'other'),scenario(3,'p1',210,'other'),
  {...scenario(4,'p1',100),targets:''}, {...scenario(5,'p1',500),scenario:'murder_row_24'}];
const report = render(input);
assert.equal(report.groups.length,2);
assert.equal(render(input,true).html,report.html);
const withoutChart = render(input,false);
assert.equal(withoutChart.groups.length,0);
assert(!withoutChart.html.includes('data-chart='));
assert.equal(withoutChart.html,report.html.slice(report.html.indexOf('<section class="character">')));
assert.equal(report.groups[0].rows.size,4);
assert.deepEqual([...report.groups[0].counts].sort((a,b)=>a-b), [2,10]);
assert.equal([...report.groups[0].rows.values()][0].values.get(2).dps.mean,150);
assert.equal((report.html.match(/data-chart=/g)||[]).length,2);
assert(!report.html.includes('data-metric="prioritydps"'));
assert(!render(input.slice(0,1)).html.includes('data-chart='));
assert(!render([input[0],input[2]]).html.includes('data-chart='));
assert(report.html.includes('data-gain'));
const a = scenario(1,'p1',100), b = scenario(1,'p2',200), c = scenario(2,'p1',0);
a.actors[1].values.dps.mean = 105;
b.actors[1].values.dps.mean = 190;
b.actors.push({name:'Other',values:{dps:{mean:220}}});
b.actors[0].values.prioritydps = {mean:80};
b.actors[1].values.prioritydps = {mean:100};
c.actors[1].values.dps.mean = 12;
const sample = render([a,b,c,scenario(3,'p1',500)]);
const gains = sample.chartRows(sample.groups[0],'dps',true);
assert.equal(gains.length,3);
assert.deepEqual(Array.from(gains,row=>Math.round(row.points.get(1))),[5,-5,10]);
assert(!gains[0].points.has(2));
assert.equal(Math.round(gains[0].points.get(3)),10);
const priority = sample.chartRows(sample.groups[0],'prioritydps',true);
assert.equal(priority.length,1);
assert.equal(priority[0].points.get(1),25);
function initialGain(scenarios) {
  const {groups, mountChart} = render(scenarios);
  const node = () => ({
    setAttribute(key,value) { this[key] = value; },
    querySelector:node, querySelectorAll:()=>[]
  });
  const gain = node(), key = node();
  key.querySelectorAll = selector => selector === 'strong'
    ? Array.from(key.innerHTML.matchAll(/<strong>/g),node) : [];
  const controls = {
    '[data-metric]':{dataset:{metric:'dps'}}, '[data-gain]':gain,
    '.chart-plot':{clientWidth:500,firstElementChild:node()}, '.chart-key':key
  };
  mountChart({open:true,querySelector:s=>controls[s] ?? node(),querySelectorAll:()=>[]},groups[0]);
  return gain['aria-pressed'];
}
assert.equal(initialGain(input),true);
assert.equal(initialGain(input.map(s=>({...s,actors:s.actors.slice(0,1)}))),false);
assert.equal(initialGain([scenario(1,'p1',0),scenario(2,'p1',0)]),false);
if (process.argv[2]) {
  const page = fs.readFileSync(process.argv[2],'utf8');
  const data = JSON.parse(page.match(/application\/json">([\s\S]*?)<\/script>/)[1]);
  const {groups}=render(data.scenarios);
  assert.equal(groups.length,1);
  assert.equal(groups[0].rows.size,2);
  assert.deepEqual([...groups[0].counts].sort((a,b)=>a-b), [1,2,3,4,5,6,7,8]);
  for(const row of groups[0].rows.values()) assert.equal(row.values.size,8);
}
console.log('Target sweep checks passed');
