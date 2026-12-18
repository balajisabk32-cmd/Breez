function workerMain(){
  const vision={};
  loadVision(vision);
  let model,engine,small,lastProbe=-Infinity;
  onmessage=async({data})=>{
    const {bitmap,t,assets}=data;
    try{
      if(assets){
        const decode=s=>Uint8Array.from(atob(s),c=>c.charCodeAt(0));
        const wasm=URL.createObjectURL(new Blob([decode(assets.wasm)],{type:'application/wasm'}));
        const loader=URL.createObjectURL(new Blob([assets.loader],{type:'application/javascript'}));
        model=await vision.HandLandmarker.createFromOptions({wasmLoaderPath:loader,wasmBinaryPath:wasm},{
          baseOptions:{modelAssetBuffer:decode(assets.model)},runningMode:'VIDEO',numHands:2,
          minHandDetectionConfidence:config.detection,minHandPresenceConfidence:config.presence,
          minTrackingConfidence:config.tracking
        });
        URL.revokeObjectURL(wasm);
        URL.revokeObjectURL(loader);
        small=new OffscreenCanvas(config.regionWidth,config.regionHeight).getContext('2d',{willReadFrequently:true});
        engine=new HandPair();
        postMessage({ready:true});
        return;
      }
      const start=performance.now();
      const betweenProbes=data.live && t-lastProbe<config.probeMs &&
        engine.tracks.some(h=>h.source==='region') &&
        engine.tracks.every(h=>!h.filter || h.state==='TEMPORARILY_LOST');
      const result=betweenProbes?{landmarks:[]}:model.detectForVideo(bitmap,t);
      if(!betweenProbes)lastProbe=t;
      small.drawImage(bitmap,0,0,config.regionWidth,config.regionHeight);
      const pixels=small.getImageData(0,0,config.regionWidth,config.regionHeight).data;
      const slots=engine.update(result,t,pixels);
      postMessage({bitmap,t,slots,hands:result.landmarks,tracks:engine.tracks.map(h=>h.snapshot(t)),
        events:engine.events,ms:performance.now()-start},[bitmap]);
    }catch(error){
      bitmap?.close();
      postMessage({error:String(error)});
    }
  };
}
function makeWorker(){
  const source=['const config='+JSON.stringify(config)+';',loadVision.toString(),trackingCode.toString(),
    'const {HandPair}=trackingCode(config);','('+workerMain.toString()+')()'];
  const url=URL.createObjectURL(new Blob(source,{type:'application/javascript'}));
  const worker=new Worker(url);
  URL.revokeObjectURL(url);
  return worker;
}
