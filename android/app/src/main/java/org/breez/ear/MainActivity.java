package org.breez.ear;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.*;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.Locale;

/** Foreground-only microphone test. No recording is written to disk. */
public final class MainActivity extends Activity {
    private Button listen,replay;
    private TextView state,events;
    private LinearLayout layout;
    private volatile boolean running;
    private Forest forest;
    private int padding;
    private TextView text(String s,int size,int color){
        TextView v=new TextView(this);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        v.setPadding(0,padding/2,0,padding/2);layout.addView(v);return v;
    }
    private Button button(String label){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);
        layout.addView(b);return b;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        padding=(int)(20*getResources().getDisplayMetrics().density);
        ScrollView scroll=new ScrollView(this);
        layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(padding,padding*2,padding,padding*2);
        scroll.addView(layout);setContentView(scroll);
        text("INHALER EAR    /    AUDIO LAB",13,0xff00685f);
        text("Sound timeline",30,0xff142f40);
        text("Experimental sound labels only. Use a drug-free trainer or a test sound. Never repeat a dose for this test.",16,0xff415662);
        state=text("Ready  ·  Offline",17,0xff00685f);
        listen=button("Start microphone test (15 s)");
        replay=button("Run synthetic replay");
        text("Times from first sample  ·  Scores are uncalibrated",13,0xff415662);
        events=text("No events yet",16,0xff142f40);
        events.setTextIsSelectable(true);
        listen.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if(running){running=false;listen.setEnabled(false);return;}
                if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},7);
                else begin(true);
            }
        });
        replay.setOnClickListener(new View.OnClickListener(){public void onClick(View v){begin(false);}});
        if(saved==null && getIntent().getBooleanExtra("replay",false)) begin(false);
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] result){
        super.onRequestPermissionsResult(code,permissions,result);
        if(code==7) state.setText(result.length>0 && result[0]==PackageManager.PERMISSION_GRANTED ?
            "Microphone enabled. Tap Start when ready." : "Microphone unavailable. Replay still works.");
    }
    @Override public void onPause(){running=false;super.onPause();}
    private void begin(final boolean live){
        running=true;replay.setEnabled(false);listen.setEnabled(live);
        listen.setText(live?"Stop microphone":"Preparing replay");
        state.setText("Loading offline model…");events.setText("");
        new Thread(new Runnable(){public void run(){process(live);}},"EarAnalysis").start();
    }
    private void showStatus(final String value){
        runOnUiThread(new Runnable(){public void run(){state.setText(value);}});
    }
    private void process(boolean live){
        AudioRecord mic=null;
        String status;
        final StringBuilder log=new StringBuilder();
        try{
            if(forest==null) forest=new Forest(getAssets().open("stream.bin"));
            InhalerDetector detector=new InhalerDetector(forest,16000,new InhalerDetector.Listener(){
                public void event(String type,long ms,double score){
                    if(log.length()>0) log.append(',');
                    log.append(InhalerDetector.json(type,ms,score));
                    final String line=String.format(Locale.ROOT,"%5.2f s    %s    %.2f\n",ms/1000.,type.replace('_',' '),score);
                    runOnUiThread(new Runnable(){public void run(){events.append(line);}});
                }
            });
            if(live && running){
                int min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
                if(min<=0) throw new IOException("16 kHz input unavailable");
                mic=new AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,Math.max(32000,min*2));
                mic.startRecording();
                if(mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING) throw new IOException("Microphone busy");
            }
            long begin=SystemClock.elapsedRealtime();
            short[] buf=new short[800];
            int total=0,peak=0,limit=(live?15:4)*16000;
            while(running && total<limit){
                int count=Math.min(buf.length,limit-total);
                if(live){
                    count=mic.read(buf,0,count);
                    if(count<=0) throw new IOException("Microphone read failed");
                }else{
                    for(int i=0;i<count;i++){
                        int t=total+i;
                        buf[i]=(short)(t==16000?24000:(t>24000 && t<40000?4000*Math.sin(t*0.14):0));
                    }
                }
                for(int i=0;i<count;i++) peak=Math.max(peak,Math.abs((int)buf[i]));
                detector.accept(buf,count);total+=count;
                if(live && total%4000<count) showStatus(String.format(Locale.ROOT,"Listening  ·  %.1f / 15 s",total/16000.));
            }
            detector.finish();
            long elapsed=SystemClock.elapsedRealtime()-begin;
            status=(live?"Microphone":"Synthetic replay")+"  ·  "+total+" samples / "+elapsed+" ms";
            if(peak==0) status+="  ·  Silent input";
            String report="{\"source\":\""+(live?"microphone":"synthetic")+"\",\"sample_rate\":16000,\"sync_valid\":false,\"breath_heard\":"+(log.indexOf("inhale_start")>=0)+",\"samples\":"+total+
                ",\"elapsed_ms\":"+elapsed+",\"peak\":"+peak+",\"events\":["+log+"]}";
            try(FileOutputStream f=openFileOutput(live?"microphone.json":"replay.json",MODE_PRIVATE)){f.write(report.getBytes("UTF-8"));}
        }catch(Exception e){status="Test stopped. "+e.getMessage();}
        finally{if(mic!=null) mic.release();}
        final String message=status;
        runOnUiThread(new Runnable(){public void run(){
            running=false;state.setText(message);listen.setEnabled(true);replay.setEnabled(true);
            listen.setText("Start microphone test (15 s)");
            if(events.length()==0) events.setText("No sound events identified");
        }});
    }
}
