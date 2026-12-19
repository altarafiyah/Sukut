package com.osama.cleanwave

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import kotlin.math.*

/** Deterministic chord, speech and combined-signal checks. No live audio collection. */
class IsolationProbeTest {
    @Test fun measure() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val c = ins.targetContext
        val wav = ins.context.assets.open("clean-speech-reference.wav").use { it.readBytes() }
        val start = wav.size - 480000 * 4
        val n = 960 * 200
        fun sample(x:ByteArray,i:Int) = ((x[i].toInt() and 255) or (x[i+1].toInt() shl 8))/32768.0
        val speech = DoubleArray(n) { sample(wav,start+4*(it+48000)) }
        val song = DoubleArray(n) {
            val f = doubleArrayOf(220.0,261.63,329.63,196.0)[it/24000%4]
            val p = 2*PI*(it%24000)*f/48000
            .11 * (sin(p)+.6*sin(1.5*p)+.5*sin(2*p)+.35*sin(3*p)) * exp(-(it%24000)/16000.0)
        }
        for (bg in listOf(0,-10,-100)) for (kind in 0..3) {
            val input=DoubleArray(n) { (if(kind==0)0.0 else speech[it])+(if(kind==1)0.0 else song[it]*(if(kind==2)0.3 else 1.0)) }
            val result=DoubleArray(n)
            var a=0.0; var b=0.0; var clipped=0; var zeros=0
            StreamingCleaner(AssetSeal.model(c),AssetSeal.bytes(c,"window_576_q15.bin"),
                AssetSeal.bytes(c,"window_960_q15.bin"),false).use { m ->
                m.setSourceMix(0,-100,bg)
                val out=ByteArray(m.outputFrames*4)
                var pos=0
                repeat(200) { h ->
                    val buf=ByteArray((if(h==0)m.firstInputFrames else m.inputFrames)*4)
                    repeat(buf.size/4) { i ->
                        val v=input.getOrElse(pos++){0.0}.coerceIn(-1.0,.9999)
                        val y=(v*32768).toInt()
                        buf[i*4]=y.toByte();buf[i*4+1]=(y shr 8).toByte()
                        buf[i*4+2]=buf[i*4];buf[i*4+3]=buf[i*4+1]
                        a+=v*v
                    }
                    m.process(buf,h==0,out,0)
                    if(out.all {it==0.toByte()})zeros++
                    repeat(m.outputFrames) {
                        val v=sample(out,4*it);result[h*m.outputFrames+it]=v;b+=v*v
                        if(abs(v)>.9995)clipped++
                    }
                }
            }
            val db=10*log10((b+1e-10)/a)
            // Joint regression separates leakage correlated with the chord from speech gain.
            // Exclude the first second to avoid startup overlap and model warm-up.
            var ss=0.0;var mm=0.0;var sm=0.0;var sy=0.0;var my=0.0
            for(i in 48000 until n) {
                val s=speech[i];val music=song[i]*(if(kind==2).3 else 1.0)
                ss+=s*s;mm+=music*music;sm+=s*music;sy+=s*result[i];my+=music*result[i]
            }
            val det=ss*mm-sm*sm
            val voiceDb=20*log10(abs((sy*mm-my*sm)/det)+1e-9)
            val chordDb=20*log10(abs((my*ss-sy*sm)/det)+1e-9)
            android.util.Log.i("SukutQA","bg=$bg signal=$kind outputRelativeDb=$db zeroBlocks=$zeros clips=$clipped voiceDb=$voiceDb chordDb=$chordDb")
            check(db.isFinite() && clipped==0 && (kind!=1 || db > -12))
            if (kind != 0) check(voiceDb in -3.0..1.0) { "Unexpected speech level $voiceDb dB" }
            if (kind != 1) check(chordDb < -10.0) { "Chord leaked at $chordDb dB" }
        }
    }
}
