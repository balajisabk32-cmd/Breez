import org.breez.ear.*;
import java.io.*;
import java.util.*;

/** Reads little-endian PCM sessions from stdin for desktop parity and event tests. */
public class Replay {
    public static void main(String[] args) throws Exception {
        Forest forest=new Forest(new FileInputStream(args[0]));
        DataInputStream in=new DataInputStream(new BufferedInputStream(System.in));
        while(true){
            int n;
            try { n=in.readInt(); } catch(EOFException eof){break;}
            int rate=in.readInt(), block=in.readInt();
            short[] data=new short[n];
            for(int i=0;i<n;i++) data[i]=Short.reverseBytes(in.readShort());
            if(block==0){
                System.out.println(Arrays.toString(forest.predict(data)));continue;
            }
            List<String> result=new ArrayList<>();
            InhalerDetector d=new InhalerDetector(forest,rate,(k,t,s)->result.add(InhalerDetector.json(k,t,s)));
            for(int i=0;i<n;i+=block){
                short[] chunk=Arrays.copyOfRange(data,i,Math.min(n,i+block));
                d.accept(chunk,chunk.length);
            }
            d.finish();
            System.out.println("["+String.join(",",result)+"]");
        }
    }
}
