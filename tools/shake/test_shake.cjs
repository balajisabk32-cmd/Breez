const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const path = require("node:path");
const read=name=>fs.readFileSync(path.join(__dirname,name),'utf8');
for (const name of ['worker.js','app.js']) new vm.Script(read(name));
const {ShakeCounter, HandMotion, HandPair} = vm.runInNewContext(
  [read('config.js'),read('tracking.js'),'trackingCode(config)'].join('\n'));
function count(points) {
  const c = new ShakeCounter();
  points.forEach((y,i)=>c.observe(y,i*180));
  return c;
}
assert.equal(count([30,31,29,32,28,30]).count,0);
assert.equal(count([30,40,50,60,70]).count,0);
assert.equal(count([30,55,30]).count,0);
assert.equal(count([30,50,30,50,30,50]).count,2);
assert.equal(count([30,50,30,50,30,50]).duration,.72);
const motion = new HandMotion();
function hand(y) {
  return Array.from({length:21},()=>({x:.4,y:y/180}));
}
for(let i=0;i<8;i++)motion.update(null,i*100);
assert.equal(motion.counter.count,0);
[30,50,30,50,30,50].forEach((y,i)=>motion.update(hand(y),900+i*120));
assert.equal(motion.counter.count,2);
motion.update(null,1800);
motion.update(hand(30),1900);
assert.equal(motion.counter.count,2);
const fingers = new HandMotion();
for(let i=0;i<20;i++){
  const landmarks=hand(50);
  for(const j of [4,8,12,16,20])landmarks[j].y+=.1*(i%2);
  fingers.update(landmarks,i*100);
}
assert.equal(fingers.counter.count,0);
console.log("Passed hand presence, empty-hand motion, fingertip flexion, loss, jitter, lift and duration.");
const pair=new HandPair();
for(let i=0;i<9;i++){
  const hands=[hand(i%2?75:45),hand(50)];
  hands[1].forEach(p=>p.x=.8);
  const labels=[[{categoryName:'Left'}],[{categoryName:'Right'}]];
  if(i%2){hands.reverse();labels.reverse();}
  pair.update({landmarks:hands,handedness:labels},i*120);
}
assert.equal(pair.tracks[0].counter.count,4);
assert.equal(pair.tracks[1].counter.count,0);
console.log("Passed two hands with one stationary and alternating detection order.");

function fist(y,x=.35){
  const points=hand(y*180);
  for(const p of points)p.x=x;
  points[0].y+=.09;
  points[9].y-=.09;
  points[5].x-=.08;
  points[17].x+=.08;
  return points;
}
function region(y,x=.35){
  const pixels=new Uint8Array(160*120*4);
  for(let j=-11;j<=11;j++)for(let i=-14;i<=14;i++){
    pixels.set([130,100,85,255],4*((Math.round(120*y)+j)*160+Math.round(160*x)+i));
  }
  return pixels;
}
const fast=new HandPair();
for(let i=0;i<=60;i++){
  const y=.5+.12*Math.cos(Math.PI*i/3);
  const lost=i>=8 && i<=21;
  fast.update({landmarks:lost?[]:[fist(y)]},i*40,region(y));
  if(i===11){
    assert.equal(fast.tracks[0].state,'TEMPORARILY_LOST');
    assert.equal(fast.tracks[0].source,'region');
  }
  if(i===21)assert.ok(fast.tracks[0].counter.count>=3);
  if(i===23)assert.equal(fast.tracks[0].state,'HAND_VISIBLE');
}
assert.equal(fast.tracks[0].counter.count,10);
for(let i=61;i<=90;i++){
  fast.update({landmarks:[]},i*40,region(.5+.15*Math.cos(i),.8));
}
assert.equal(fast.tracks[0].counter.count,10);
assert.equal(fast.tracks[0].state,'HAND_LOST');
const jitter=new HandPair();
for(let i=0;i<21600;i++){
  jitter.update({landmarks:[fist(.5+.006*Math.sin(i*1.9))]},i*1000/30);
}
assert.equal(jitter.tracks[0].counter.count,0);
const camera=new HandPair();
for(let i=0;i<24;i++){
  const pixels=region(.5);
  if(i%2)pixels.fill(200);
  camera.update({landmarks:[fist(.5+.15*Math.cos(i))]},i*80,pixels);
}
assert.equal(camera.tracks[0].counter.count,0);
const interrupted=new HandPair();
for(let i=0;i<14;i++){
  const x=i===5?.85:.35;
  const categoryName=i===5?'Right':'Left';
  interrupted.update({landmarks:[fist(.5,x)],handedness:[[{categoryName}]]},i*50,region(.5,x));
}
assert.equal(interrupted.tracks[0].label,'Left');
assert.equal(interrupted.tracks[0].counter.count,0);
const noSeed=new HandPair();
for(let i=0;i<100;i++)noSeed.update({landmarks:[]},i*50,region(.5+.16*Math.sin(i)));
assert.equal(noSeed.tracks[0].counter.count,0);
assert.equal(noSeed.tracks[1].counter.count,0);
console.log('Passed fast fist, region bridge, automatic return, off-hand distractor, camera change and 720 s jitter.');
