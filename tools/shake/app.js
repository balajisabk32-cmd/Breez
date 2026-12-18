const el=id=>document.getElementById(id);
const video=document.querySelector('video'),canvas=document.querySelector('canvas');
const ctx=canvas.getContext('2d');
const capture=document.createElement('canvas'), draw=capture.getContext('2d');
let session,recording;
const fixed=n=>n.toFixed(2);

function stop(message='Stopped'){
  const old=session;
  session=null;
  old?.worker?.terminate();
  video.onseeked=video.onloadeddata=video.onerror=null;
  old?.stream?.getTracks().forEach(track=>track.stop());
  video.pause();
  video.srcObject=null;
  video.removeAttribute('src');
  video.load();
  el('message').textContent=message;
  el('start').disabled=false;
  el('again').disabled=!recording;
  el('stop').disabled=true;
}
function show(s,data){
  const {bitmap,t,hands,slots,tracks,events,ms}=data;
  const w=canvas.width,h=canvas.height;
  ctx.drawImage(bitmap,0,0,w,h);
  bitmap.close();
  ctx.font='bold 15px system-ui';
  ctx.lineWidth=2;
  const lines=[];
  for(const [i,track] of tracks.entries()){
    const {id,state,source,p,pred,label,confidence,vx,vy,acc,phase,hz,lost,count}=track;
    const color=track.invalid||!p?'#ff5265':source==='region'?'#42aaff':source==='landmarks'?'#39ff98':'#ffda39';
    lines.push(id+' · '+state+' · '+(label||'—')+' · MediaPipe handedness '+(confidence==null?'—':fixed(confidence))+
      ' · '+count+' shakes\n'+source+' · loss '+Math.round(lost)+' ms · confirmation '+Math.min(track.confirmed,config.confirm)+'/'+config.confirm+
      ' · velocity ('+fixed(vx)+', '+fixed(vy)+')/s · ay '+fixed(acc)+'/s² · '+phase+' · '+fixed(hz)+' Hz');
    if(!p)continue;
    ctx.fillStyle=ctx.strokeStyle=color;
    const points=hands[slots.indexOf(i)];
    if(source==='landmarks' && points){
      for(const point of points)ctx.fillRect(point.x*w-2,point.y*h-2,4,4);
    }
    const center=source==='prediction'&&pred?pred:p;
    const x=(center.x-p.size/2)*w,y=(center.y-p.size/2)*h;
    ctx.strokeRect(x,y,p.size*w,p.size*h);
    ctx.fillText(id+' '+source+' '+(vy>0?'↓':'↑'),Math.max(2,x),Math.max(16,y-5));
    if(pred){
      ctx.fillStyle='#ffda39';
      ctx.fillRect(pred.x*w-6,pred.y*h-1,12,2);
      ctx.fillRect(pred.x*w-1,pred.y*h-6,2,12);
    }
  }
  const now=performance.now();
  if(!s.frames)s.start=now;
  else s.longest=Math.max(s.longest,now-s.last);
  s.frames++;
  s.last=now;
  s.total+=ms;
  const avg=(s.frames-1)*1000/(now-s.start||1);
  el('stats').textContent='FPS current / average / minimum  '+fixed(s.fps)+' / '+fixed(avg)+' / '+fixed(s.longest?1000/s.longest:0)+
    '\nProcessing last / average  '+fixed(ms)+' / '+fixed(s.total/s.frames)+' ms';
  el('debug').textContent=lines.join('\n\n');
  const [a,b]=tracks;
  el('result').textContent=(a.count+b.count)+' shakes · Hand A '+a.count+' · Hand B '+b.count+' · '+fixed(a.duration+b.duration)+' s';
  el('message').textContent=(s.replay?'Replay':'Live')+' · '+(t/1000).toFixed(3)+' s · '+tracks.map(h=>h.id+' '+h.state).join(' · ');
  if(events.length){
    const log=el('log');
    log.value+=events.map(([time,id,msg])=>(time/1000).toFixed(3)+' s · '+id+' · '+msg+'\n').join('');
    log.scrollTop=log.scrollHeight;
  }
}
// Suppress the old tester's baked-in green finger dots before running fresh inference.
function cleanRecording(){
  const {width,height}=capture;
  const frame=draw.getImageData(0,0,width,height);
  const rgb=frame.data;
  for(let y=0;y<height;y++){
    for(let x=4;x<width-4;x++){
      const i=4*(y*width+x);
      if(rgb[i+1]-rgb[i]<config.overlayGreen || rgb[i+1]-rgb[i+2]<config.overlayGreen/2)continue;
      for(let k=i;k<i+3;k++)rgb[k]=(rgb[k-16]+rgb[k+16])/2;
    }
  }
  draw.putImageData(frame,0,0);
}
function send(s,t){
  if(session!==s || s.busy || t<=s.sent)return;
  s.busy=true;
  s.sent=t;
  draw.drawImage(video,...s.crop,0,0,capture.width,capture.height);
  if(s.screen)cleanRecording();
  createImageBitmap(capture).then(bitmap=>{
    if(session!==s){bitmap.close();return;}
    s.worker.postMessage({bitmap,t,live:!s.replay},[bitmap]);
  }).catch(s.fail);
}
function next(s){
  if(session!==s)return;
  if(s.replay){
    // Seek one sample at a time. Model latency must never skip a recorded reversal.
    const time=s.frames/config.replayRate;
    if(time>=video.duration){stop('Replay complete · '+s.frames+' frames');return;}
    video.onseeked=()=>send(s,video.currentTime*1000);
    video.currentTime=time;
  }else{
    const step=(_,meta)=>{
      if(session!==s)return;
      send(s,(meta?.mediaTime??video.currentTime)*1000);
      if(video.requestVideoFrameCallback)video.requestVideoFrameCallback(step);
      else requestAnimationFrame(step);
    };
    step();
  }
}
async function openSource(s){
  if(s.replay){
    await new Promise((resolve,reject)=>{
      video.onloadeddata=resolve;
      video.onerror=()=>reject(Error('Cannot decode this video'));
      video.src=recording;
    });
  }else{
    const stream=await navigator.mediaDevices.getUserMedia({video:{facingMode:'user',width:{ideal:640},height:{ideal:480}},audio:false});
    if(session!==s){stream.getTracks().forEach(track=>track.stop());return;}
    s.stream=stream;
    video.srcObject=stream;
    await video.play();
  }
  if(session!==s)return;
  const w=video.videoWidth,h=video.videoHeight;
  s.screen=s.replay && el('crop').checked && w===1904 && h===962;
  s.crop=s.screen?
    config.recordingCrop.map((v,i)=>Math.round(v*(i%2?h:w))):[0,0,w,h];
  capture.width=config.width;
  capture.height=Math.round(config.width*s.crop[3]/s.crop[2]);
  draw.imageSmoothingQuality='high';
  canvas.width=2*capture.width;
  canvas.height=2*capture.height;
  next(s);
}
function start(replay){
  stop('Loading hand detector…');
  el('start').disabled=el('again').disabled=true;
  el('stop').disabled=false;
  el('log').value='';
  const s=session={replay,frames:0,total:0,longest:0,fps:0,sent:-1};
  s.fail=e=>{if(session===s)stop('Error · '+(e.message||e));};
  try{
    s.worker=makeWorker();
    s.worker.onerror=s.fail;
    s.worker.onmessage=({data})=>{
      if(session!==s){data.bitmap?.close();return;}
      if(data.error)return s.fail(data.error);
      if(data.ready)return openSource(s).catch(s.fail);
      if(s.last)s.fps=1000/(performance.now()-s.last);
      show(s,data);
      s.busy=false;
      if(replay)next(s);
    };
    s.worker.postMessage({assets:handAssets});
  }catch(error){s.fail(error);}
}
el('start').onclick=()=>start(false);
el('stop').onclick=()=>stop();
el('again').onclick=()=>start(true);
el('file').onchange=e=>{
  const file=e.target.files[0];
  if(!file)return;
  if(recording)URL.revokeObjectURL(recording);
  recording=URL.createObjectURL(file);
  e.target.value='';
  start(true);
};
window.addEventListener('pagehide',()=>stop());
document.addEventListener('visibilitychange',()=>{if(document.hidden && session && !session.replay)stop();});
