function trackingCode(c){
  const W=c.regionWidth,H=c.regionHeight;
  const clamp=(v,lo,hi)=>Math.max(lo,Math.min(hi,v));
  const dist=(a,b)=>Math.hypot(a.x-b.x,a.y-b.y);
  function geometry(hand,label){
    const palm=[0,5,9,13,17].map(i=>hand[i]);
    const center=key=>palm.reduce((sum,p)=>sum+p[key],0)/palm.length;
    const size=Math.max(c.minSize,dist(hand[0],hand[9]),dist(hand[5],hand[17]) || c.defaultSize);
    return {x:center('x'),y:center('y'),size,wrist:hand[0],label:label?.categoryName,confidence:label?.score};
  }
  function overlap(a,b){
    const span=(a.size+b.size)/2;
    return Math.max(0,1-Math.abs(a.x-b.x)/span)*Math.max(0,1-Math.abs(a.y-b.y)/span);
  }
  class ShakeCounter {
    constructor(){this.count=0;this.duration=0;this.resetMotion();}
    resetMotion(){this.anchor=null;this.sign=0;this.strokes=0;this.hz=0;this.lastCount=-Infinity;}
    observe(y,t,threshold=12,x=0){
      const p={x,y,t};
      if(!this.anchor){this.anchor=p;this.first=t;return;}
      const dy=y-this.anchor.y,dir=Math.sign(dy);
      if(this.sign && t-this.turn>c.maxStroke){
        this.resetMotion();this.anchor=p;this.first=t;return 'Rejected · stroke timeout';
      }
      if(this.sign && dir===this.sign){
        this.amplitude+=Math.abs(dy);
        this.anchor=p;
        return;
      }
      if(Math.abs(dy)<Math.max(threshold,this.sign?this.amplitude*(this.strokes===1?c.returnRatio:c.reversal):0)){
        if(!this.sign && (t-this.anchor.t>c.maxStroke || Math.abs(dy)<threshold*c.idleRatio)){
          this.anchor=p;this.first=t;
        }
        return;
      }
      const ms=t-this.anchor.t;
      if(ms<c.minStroke)return;
      if(ms>c.maxStroke || Math.abs(x-this.anchor.x)>Math.abs(dy)*c.lateralRatio){
        this.resetMotion();this.anchor=p;this.first=t;
        return 'Rejected · timing or lateral movement';
      }
      this.sign=dir;
      this.amplitude=Math.abs(dy);
      this.anchor=p;
      this.turn=t;
      this.strokes++;
      this.hz=500*this.strokes/(t-this.first);
      // Hold the first full cycle until another reversal rules out a lone lift and return.
      if(this.strokes===2)this.firstReturn=t;
      const completed=this.strokes===3?this.firstReturn:t;
      if((this.strokes===3 || (this.strokes>=4 && this.strokes%2===0)) && completed-this.lastCount>=c.cooldown){
        this.duration+=(completed-(this.strokes===3?this.first:this.lastCount))/1000;
        this.lastCount=completed;
        this.count++;
        return 'Accepted · cycle '+this.count;
      }
    }
  }
  // Alpha-beta constant-velocity filter. Extrapolation is for matching and display only.
  class Filter {
    constructor(p,t){this.p=p;this.t=t;this.vx=this.vy=this.acc=0;}
    predict(t){
      const dt=Math.min(c.prediction,t-this.t)/1000;
      const limit=this.p.size*c.predictionSpan;
      return {...this.p,x:this.p.x+clamp(this.vx*dt,-limit,limit),y:this.p.y+clamp(this.vy*dt,-limit,limit)};
    }
    update(p,t){
      const dt=Math.max(1,t-this.t)/1000;
      const pred=this.predict(t),old=this.vy;
      for(const axis of ['x','y']){
        const residual=p[axis]-pred[axis];
        this['v'+axis]=clamp(this['v'+axis]+c.beta*residual/dt,-c.maxSpeed,c.maxSpeed);
        p[axis]=pred[axis]+c.alpha*residual;
      }
      this.acc=(this.vy-old)/dt;
      this.p=p;this.t=t;
    }
  }
  // A fixed palm appearance template prevents recursive updates from learning the background.
  // Score horizontal strips in a narrow corridor around the last confirmed palm.
  class Region {
    constructor(p,pixels){
      this.origin={...p,x:p.x+(p.wrist.x-p.x)*c.wristBias};
      this.rows=new Float32Array(H);
      const samples=[];
      for(let y=-3;y<=3;y++)for(let x=-4;x<=4;x++){
        const k=4*(Math.round(p.y*H+y)*W+Math.round(p.x*W+x));
        if(k>=0 && k<pixels.length)samples.push([pixels[k]-pixels[k+1],pixels[k+1]-pixels[k+2],pixels[k+1]]);
      }
      this.color=[0,1,2].map(i=>samples.map(s=>s[i]).sort((a,b)=>a-b)[samples.length>>1]);
    }
    locate(rgb,last,pred,other){
      const {x,y,size}=this.origin;
      const left=Math.max(0,Math.round((x-size*c.searchX)*W));
      const right=Math.min(W,Math.round((x+size*c.searchX)*W));
      const [rg,gb,light]=this.color;
      const radius=Math.max(3,Math.round(size*H*.46));
      let best=0,center=0;
      this.rows.fill(0);
      for(let j=0;j<H;j++){
        let sum=0;
        for(let i=left;i<right;i++){
          const k=(j*W+i)*4,g=rgb[k+1];
          const error=Math.abs(rgb[k]-g-rg)+Math.abs(g-rgb[k+2]-gb)+c.templateLight*Math.abs(g-light);
          sum+=Math.max(0,1-error/c.colorTolerance);
        }
        this.rows[j]=sum/(right-left);
      }
      for(let j=radius;j<H-radius;j++){
        const candidate={x,y:j/H,size};
        if(Math.abs(j/H-y)>size*c.searchY || Math.abs(j/H-last.y)>size*c.searchY)continue;
        if(other && overlap(candidate,other)>c.overlap)continue;
        let sum=0;
        for(let i=j-radius;i<=j+radius;i++)sum+=this.rows[i];
        const score=sum/(2*radius+1)-c.predictionPenalty*Math.min(2,Math.abs(j/H-pred.y)/size);
        if(score>best){best=score;center=j;}
      }
      if(best<c.minScore)return null;
      // Validate overlap against a vertically expanded search box during fast reversals.
      const p={x,y:center/H,size,score:best};
      if(overlap({...pred,size:size*(1+2*c.searchY)},p)<c.overlap)return null;
      return p;
    }
  }
  class HandMotion {
    constructor(id='A'){
      this.id=id;
      this.counter=new ShakeCounter();
      this.state='HAND_LOST';
      this.label=null;
      this.confirmed=0;
    }
    update(hand,t){this.step(hand?geometry(hand):null,t,null,null,()=>{});}
    step(p,t,rgb,other,log){
      const prev=this.filter?.p;
      const age=this.filter?t-this.filter.t:Infinity;
      this.pred=age<=c.prediction?this.filter.predict(t):null;
      this.source='none';
      this.invalid=false;
      if(this.filter && (age>c.maxLost || t-this.seen>c.maxRegion)){
        if(this.counter.strokes%2 || this.counter.strokes===2)log('Rejected · incomplete sequence');
        log('HAND_LOST');
        this.filter=this.region=this.pred=null;
        this.confirmed=0;
        this.counter.resetMotion();
        this.state='HAND_LOST';
      }
      if(p){
        if(this.state!=='HAND_VISIBLE'){
          this.confirmed++;
          this.state='REACQUIRING';
          if(this.confirmed>=c.confirm){
            log(this.ever?'Reacquired':'Acquired');
            this.ever=true;
            this.state='HAND_VISIBLE';
          }
        }
        if(this.state==='HAND_VISIBLE'){
          this.source='landmarks';
          if(p.label && p.label!==this.label){
            this.votes=this.pendingLabel===p.label?this.votes+1:1;
            this.pendingLabel=p.label;
            if(!this.label || this.votes>=c.confirm)this.label=p.label;
          }else this.votes=0;
          this.confidence=p.confidence;
          this.seen=t;
          this.wrist=p.wrist;
          if(rgb && (!this.region || this.confirmed>=c.templateFrames))this.region=new Region(p,rgb);
          this.confirmed=Math.min(c.templateFrames,this.confirmed+1);
        }else if(!this.filter){
          this.seen=t;
          this.filter=new Filter(p,t);
          this.counter.observe(p.y,t,c.minMove,p.x);
          return;
        }else p=null;
      }else this.confirmed=0;
      if(!p){
        if(!this.filter)return;
        if(this.state==='HAND_VISIBLE')log('Landmark loss');
        if(!this.confirmed)this.state='TEMPORARILY_LOST';
        if(this.pred)log('Predicted '+this.pred.x.toFixed(3)+', '+this.pred.y.toFixed(3));
        p=rgb && this.region?.locate(rgb,prev,this.pred||prev,other);
        if(!p){
          this.source=this.pred?'prediction':'none';
          return;
        }
        this.source='region';
      }
      if(!this.filter)this.filter=new Filter(p,t);
      if(age>c.maxBridge || dist(p,this.filter.p)>p.size*c.maxJump){
        if(this.counter.sign)log('Rejected · observation gap or jump');
        this.counter.resetMotion();
        this.filter=new Filter(p,t);
      }else this.filter.update(p,t);
      const f=this.filter;
      const speed=Math.abs(f.vy)/p.size;
      const threshold=Math.max(c.minMove,p.size*(speed>c.speedCutoff?c.fastAmplitude:c.amplitude));
      const event=this.counter.observe(p.y,t,threshold,p.x);
      if(event){this.invalid=event.startsWith('Rejected');log(event);}
    }
    snapshot(t){
      const f=this.filter;
      return {id:this.id,state:this.state,source:this.source,label:this.label,confidence:this.confidence,
        p:f?.p,pred:this.pred,vx:f?.vx||0,vy:f?.vy||0,acc:f?.acc||0,invalid:this.invalid,
        lost:f?t-this.seen:0,confirmed:this.confirmed,count:this.counter.count,duration:this.counter.duration,
        phase:this.counter.sign>0?'down':this.counter.sign<0?'up':'waiting',hz:this.counter.hz};
    }
  }
  class HandPair {
    constructor(){
      this.tracks=[new HandMotion('A'),new HandMotion('B')];
      this.previous=new Uint8Array(W*H);
    }
    update(result,t,rgb){
      this.events=[];
      const hands=result.landmarks.map((h,i)=>geometry(h,(result.handednesses||result.handedness)?.[i]?.[0]));
      const cost=(i,p)=>{
        const h=this.tracks[i];
        if(!h.filter || t-h.filter.t>c.maxLost)return c.matchLimit;
        const pred=h.filter.predict(t);
        const mismatch=h.label && p.label && h.label!==p.label;
        const wrist=h.wrist?dist(p.wrist,h.wrist):0;
        return (.7*dist(p,pred)+.2*dist(p,h.filter.p)+.1*wrist)/pred.size+
          .3*(1-overlap(pred,p))+(mismatch?1.1:0);
      };
      let slots=[];
      if(hands.length===1)slots=[cost(0,hands[0])<=cost(1,hands[0])?0:1];
      if(hands.length===2)slots=cost(0,hands[0])+cost(1,hands[1])<=cost(1,hands[0])+cost(0,hands[1])?[0,1]:[1,0];
      let changed=0,total=0;
      if(rgb)for(let y=2;y<H;y+=c.cameraStep)for(let x=2;x<W;x+=c.cameraStep){
        const i=y*W+x;
        if(Math.abs(this.previous[i]-rgb[i*4+1])>c.colorTolerance)changed++;
        this.previous[i]=rgb[i*4+1];total++;
      }
      const unstable=this.initialized && changed>total*c.cameraShift;
      this.initialized=true;
      this.tracks.forEach((track,i)=>{
        const index=slots.indexOf(i);
        let p=hands[index];
        const log=message=>this.events.push([t,track.id,message]);
        if(unstable){
          track.counter.resetMotion();
          if(track.filter){log('Rejected · camera motion');track.invalid=true;}
          return;
        }
        if(p && track.filter && cost(i,p)>c.matchLimit){log('Rejected · unmatched hand');p=null;}
        track.step(p,t,rgb,hands[slots.indexOf(1-i)],log);
      });
      return slots;
    }
  }
  return {ShakeCounter,HandMotion,HandPair};
}
