package org.breez.ear;

import java.io.*;
import java.util.Arrays;

/** Java equivalent of ml/train.py. One instance per analysis thread. */
public final class Forest {
    final double[] hann=new double[200], mel=new double[26*129], dct=new double[13*26], fir=new double[41];
    final double[] cos=new double[128], sin=new double[128];
    final Tree[] trees;
    final boolean temporal;
    static final class Tree {
        int[] feature,left,right;
        double[] threshold;
        float[] probability;
        Tree(DataInputStream in,boolean temporal) throws IOException {
            int n=in.readInt();
            feature=new int[n]; left=new int[n]; right=new int[n];
            threshold=new double[n]; probability=new float[4*n];
            for(int i=0;i<n;i++){
                feature[i]=temporal?in.readShort():in.readByte();
                if(feature[i]<0) for(int k=0;k<4;k++) probability[4*i+k]=in.readFloat();
                else {threshold[i]=in.readDouble(); left[i]=in.readInt(); right[i]=in.readInt();}
            }
        }
    }
    public Forest(InputStream src) throws IOException {
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(src))){
            int magic=in.readInt();
            temporal=magic==0x45415232;
            if(!temporal && magic!=0x45415231) throw new IOException("Unknown forest format");
            for(double[] a:new double[][]{hann,mel,dct,fir})
                for(int i=0;i<a.length;i++) a[i]=in.readDouble();
            trees=new Tree[in.readInt()];
            for(int i=0;i<trees.length;i++) trees[i]=new Tree(in,temporal);
        }
        for(int i=0;i<128;i++){
            cos[i]=Math.cos(Math.PI*i/128); sin[i]=-Math.sin(Math.PI*i/128);
        }
    }
    // Bit-reversed input, forward 256 point radix-2 FFT.
    private void fft(double[] re,double[] im){
        for(int half=1;half<256;half*=2)
            for(int base=0;base<256;base+=half*2)
                for(int j=0;j<half;j++){
                    int a=base+j,b=a+half,t=j*128/half;
                    double x=re[b]*cos[t]-im[b]*sin[t], y=re[b]*sin[t]+im[b]*cos[t];
                    re[b]=re[a]-x; im[b]=im[a]-y; re[a]+=x; im[a]+=y;
                }
    }
    private static double percentile(double[] a,int i,double fraction){
        return a[i]+fraction*(a[i+1]-a[i]);
    }
    public double[] features(short[] pcm){
        if(pcm.length!=4000) throw new IllegalArgumentException("Expected 4000 samples");
        double mean=0;
        for(short s:pcm) mean+=s;
        mean/=4000;
        double[][] frames=new double[17][48];
        double[] re=new double[256],im=new double[256],p=new double[129],prev=new double[129];
        for(int f=0;f<48;f++){
            Arrays.fill(re,0); Arrays.fill(im,0);
            int z=0;
            double energy=0,last=0;
            for(int j=0;j<200;j++){
                double x=(pcm[80*f+j]-mean)/32768;
                if(j>0 && (x<0)!=(last<0)) z++;
                energy+=x*x; last=x;
                re[Integer.reverse(j)>>>24]=x*hann[j];
            }
            fft(re,im);
            double sum=1e-12;
            for(int i=0;i<129;i++){p[i]=re[i]*re[i]+im[i]*im[i];sum+=p[i];}
            double flux=0;
            for(int i=0;i<129;i++){
                double v=Math.sqrt(p[i]/sum),diff=v-prev[i];
                flux+=diff*diff; prev[i]=v;
                frames[13][f]+=p[i]/sum*i*31.25;
            }
            frames[14][f]=f==0?0:Math.sqrt(flux);
            frames[15][f]=z/199.0;
            frames[16][f]=Math.log(1e-10+energy/200);
            for(int m=0;m<26;m++){
                double band=1e-10;
                for(int i=0;i<129;i++) band+=p[i]*mel[m*129+i];
                double log=Math.log(band);
                for(int k=0;k<13;k++) frames[k][f]+=log*dct[k*26+m];
            }
        }
        double[] out=new double[temporal?187:85];
        for(int i=0;i<17;i++){
            double[] a=frames[i];
            if(temporal) for(int f=0;f<48;f++) out[85+17*(f/8)+i]+=a[f]/8;
            for(double v:a) out[i]+=v/48;
            for(int k=0;k<48;k++){
                out[i+17]+=(a[k]-out[i])*(a[k]-out[i])/48;
                if(k>0) out[i+34]+=Math.abs(a[k]-a[k-1])/47;
            }
            out[i+17]=Math.sqrt(out[i+17]);
            Arrays.sort(a);
            out[i+51]=percentile(a,4,.7); out[i+68]=percentile(a,42,.3);
        }
        return out;
    }
    public double[] predict(short[] window){
        double[] x=features(window), scores=new double[4];
        for(Tree t:trees){
            int i=0;
            while(t.feature[i]>=0)
                i=(float)x[t.feature[i]]<=t.threshold[i]?t.left[i]:t.right[i];
            for(int k=0;k<4;k++) scores[k]+=t.probability[i*4+k];
        }
        for(int k=0;k<4;k++) scores[k]/=trees.length;
        return scores;
    }
}
