// SPDX-License-Identifier: MIT
import java.io.IOException;
import java.nio.*;
import java.nio.file.*;

/** Short original interface cues, generated as mono PCM at build time. */
public final class DesktopSounds {
    private static final int RATE=48000;
    private static void tone(Path dir,String name,int length,double... notes) throws IOException {
        int frames=length*RATE/1000;
        ByteBuffer out=ByteBuffer.allocate(44+2*frames).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0x46464952).putInt(36+frames*2).putInt(0x45564157).putInt(0x20746d66)
            .putInt(16).putShort((short)1).putShort((short)1).putInt(RATE).putInt(RATE*2)
            .putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(2*frames);
        for(int i=0;i<frames;i++) {
            double sample=0;
            for(int n=0;n<notes.length;n+=4) {
                double t=i/(double)RATE-notes[n]/1000;
                if(t<0) continue;
                double phase=2*Math.PI*notes[n+1]*t;
                double env=(1-Math.exp(-t*1350))*Math.exp(-t*1000/notes[n+2]);
                sample+=env*notes[n+3]*(Math.sin(phase)+.13*Math.sin(phase*2.01)+.04*Math.sin(phase*3.05));
            }
            double edge=Math.min(1,(frames-1-i)/240.);
            out.putShort((short)(Math.tanh(sample)*edge*19000));
        }
        Files.write(dir.resolve("ui-"+name+".wav"),out.array());
    }
    public static void main(String[] args) throws IOException {
        Path dir=Paths.get(args[0]);
        tone(dir,"move",70,0,780,14,.55,0,1560,7,.13);
        tone(dir,"ok",168,0,830.61,29,.51,36,1244.51,36,.42);
        tone(dir,"back",168,0,739.99,24,.45,39,493.88,34,.52);
        tone(dir,"error",224,0,293.66,26,.52,0,311.13,32,.32,81,246.94,42,.42);
        tone(dir,"launch",410,0,493.88,55,.41,45,739.99,61,.32,88,987.77,73,.35,136,1244.51,73,.28);
        tone(dir,"return",292,0,987.77,41,.3,37,739.99,47,.31,80,622.25,57,.33);
    }
}
