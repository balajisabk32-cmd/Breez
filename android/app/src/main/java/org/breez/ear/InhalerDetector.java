package org.breez.ear;

import java.util.Arrays;
import java.util.Locale;

/** Each instance consumes a single continuous session of mono PCM16. */
public final class InhalerDetector {
    public interface Listener { void event(String name,long ms,double score); }
    private final Forest forest;
    private final Listener listener;
    private final int rate;
    private final short[] firBuffer=new short[41],window=new short[4000];
    private final double[] levels=new double[50];
    private long input,samples;
    private int fill,active=3,previous=3;
    private long start,end;
    private double score;
    private boolean finished;
    private boolean confirmed;
    public InhalerDetector(Forest forest, int rate, Listener listener){
        if(rate!=8000 && rate!=16000) throw new IllegalArgumentException("8 or 16 kHz required");
        this.forest=forest;this.rate=rate;this.listener=listener;
    }
    public void accept(short[] data,int length){
        if(finished || length<0 || length>data.length) throw new IllegalStateException();
        for(int i=0;i<length;i++){
            if(rate==8000) sample(data[i]); else resample(data[i]);
            input++;
        }
    }
    // Symmetric 41-tap lowpass ahead of decimation. Compensate 20 input samples of delay.
    private void resample(short s){
        firBuffer[(int)(input%41)]=s;
        if(input<20 || input%2!=0) return;
        double out=0;
        for(int k=0;k<41;k++) out+=firBuffer[(int)((input+41-k)%41)]*forest.fir[k];
        sample((short)Math.max(-32768,Math.min(32767,Math.round(out))));
    }
    private void sample(short value){
        window[fill++]=value; samples++;
        if(fill==4000){
            analyze();
            System.arraycopy(window,800,window,0,3200);fill=3200;
        }
    }
    private void analyze(){
        double peak=0;
        for(int f=0;f<50;f++){
            double e=0;
            for(int k=f*80;k<(f+1)*80;k++) e+=(double)window[k]*window[k];
            levels[f]=Math.sqrt(e/80);
            peak=Math.max(peak,levels[f]);
        }
        double[] p=forest.predict(window);
        int best=0;
        for(int k=1;k<4;k++) if(p[k]>p[best]) best=k;
        // Reject uncertain classifications and digital silence, without inventing missing events.
        if(peak<12 || p[best]<0.50) best=3;
        long base=samples/8-500;
        if(forest.temporal){
            if(best!=active) closeEvent();
            if(best==3) return;
            if(active==3){
                start=base==0?0:base+200;
                active=best;
                score=p[best];
                confirmed=false;
            }
            end=base+300;
            score=Math.max(score,p[best]);
            // Confirm with a second overlapping window before emitting an onset.
            if(!confirmed && end-Math.max(200,start)>=200){
                confirmed=true;
                listener.event(best==0?"actuation":best==1?"exhale_start":"inhale_start",start,score);
            }
            return;
        }
        if(best!=active) closeEvent();
        if(best!=3){
            int left=20,right=30;
            double threshold=Math.max(10,peak*0.12);
            if(active==3){
                // At a transition use a local energy edge. Never extrapolate before sample zero.
                left=base==0?0:10;
                if(best==0){
                    double maxRise=0;
                    for(int k=Math.max(1,left);k<36;k++){
                        double rise=levels[k]-levels[k-1];
                        if(rise>maxRise){maxRise=rise;left=k;}
                    }
                }else while(left<25 && levels[left]<threshold) left++;
                start=Math.max(previousEnd,base+left*10);
                score=p[best]; active=best;
            }
            while(right<50 && levels[right]>=threshold) right++;
            end=Math.max(start+10,base+right*10);
            score=Math.max(score,p[best]);
            if(best==0 && previous!=0) listener.event("actuation",start,score);
        }
        previous=best;
    }
    private long previousEnd;
    private void closeEvent(){
        if(active==3) return;
        if(active!=0 && (!forest.temporal || confirmed)){
            String name=active==1?"exhale":"inhale";
            if(!forest.temporal) listener.event(name+"_start",start,score);
            listener.event(name+"_end",end,score);
        }
        previousEnd=end;
        active=3;
    }
    public void finish(){
        if(finished) return;
        if(rate==16000) for(int i=0;i<20;i++){resample((short)0);input++;}
        closeEvent();finished=true;
    }
    public static String json(String type,long ms,double score){
        return String.format(Locale.ROOT,"{\"type\":\"%s\",\"t_ms\":%d,\"conf\":%.5f}",type,ms,score);
    }
}
