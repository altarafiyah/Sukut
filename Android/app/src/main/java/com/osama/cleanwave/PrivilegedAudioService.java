package com.osama.cleanwave;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.AttributionSource;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRouting;
import android.media.AudioTrack;
import android.media.AudioTimestamp;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.MediaRecorder;
import android.os.Process;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sukut audio worker. Started through authorised ADB, this process runs as UID 2000
 * (shell), which AOSP grants MODIFY_AUDIO_ROUTING. That lets us register a dynamic
 * AudioPolicy and replace matching playback with a REMOTE_SUBMIX loopback.
 *
 * Full-band dialogue enhancement or buffered vocal separation, both in stereo.
 */
public final class PrivilegedAudioService extends ICleanWaveService.Stub {
    private static final int CHANNELS = 2;
    private static final int BYTES_PER_SAMPLE = 2;
    private static final int ROUTE_FLAG_LOOP_BACK = 0x2;
    private static final int RULE_MATCH_ATTRIBUTE_USAGE = 0x1;
    private static final int RULE_MATCH_UID = 0x4;

    private final Object lock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Context context;
    private android.media.projection.MediaProjection projection;
    private Runnable prepareOutput;
    private AudioDeviceInfo consentOutput;
    private volatile boolean speechOutput;
    private volatile String status = "Idle";
    private AudioManager audioManager;
    private volatile PowerManager powerManager;
    private Object audioPolicy;
    /**
     * Remote-submix fallback (0.5.10, from a Huawei MatePad TGR-W09 report): where the shell
     * lacks MODIFY_AUDIO_ROUTING, registerAudioPolicy fails. The worker then records the whole
     * remote submix (needs only CAPTURE_AUDIO_OUTPUT, which the shell holds) and pins its own
     * output to the real device so it does not loop back. Chosen only by that failure, never by
     * device or Android version: every phone where the normal route works is unchanged.
     */
    private volatile boolean submixFallback;
    private AudioDeviceCallback submixOutputPin;
    private SubmixSpeakerVolume submixSpeakerVolume;
    private Object audioMix;
    private AudioRecord audioRecord;
    private AudioTrack audioTrack;
    private IOutputRouteListener routeObserver;
    private ScreenRecordingRouter recordingRouter;
    private final AtomicBoolean recordingRoutingEnabled = new AtomicBoolean();
    /** Sukut's output is kept out of captures because recorders cannot be narrowed here. */
    private volatile boolean recordingExcluded;
    private volatile BufferedAudioPipeline pipeline;
    private MusicRemovalProcessor processor;
    private boolean closing;
    private long generation;
    private volatile int musicReduction = 100;
    private volatile int processingMode = MusicRemovalProcessor.DIALOGUE;
    private volatile int voiceBoost = 0;
    private volatile int sourceVoiceDb = 0;
    private volatile int sourceMusicDb = -10;
    private volatile int sourceOtherDb = -20;
    private volatile int bufferingProfile = 0;
    private int cpuLevel;
    private boolean smartMode;
    private SmartTuner tuner;

    @Override public void setSmartMode(boolean enabled) {
        synchronized (lock) {
            if (running.get()) throw new IllegalStateException("Change mode before starting playback");
            smartMode = enabled && BuildConfig.ENGINE_RUNTIME;
            tuner = null;
            if (smartMode) cpuLevel = 0;
        }
    }

    // Called under the route lock by the existing health poll, never by the PCM thread.
    private void tunePlayback(String metrics) {
        if (tuner == null || audioTrack == null || processor == null || !running.get()) return;
        tuner.sample(android.os.SystemClock.elapsedRealtime(), metrics, audioTrack.getUnderrunCount(), processor.isStandby());
        int target = tuner.getProfile();
        if (target != bufferingProfile) {
            int old = bufferingProfile;
            bufferingProfile = target;
            try {
                int actual = audioTrack.setBufferSizeInFrames(outputBufferFrames());
                if (actual <= 0) { bufferingProfile = old; return; }
                processor.setBuffering(creditProfile());
            } catch (IllegalStateException | IllegalArgumentException unavailable) {
                bufferingProfile = old;
                return;
            }
        }
        if (cpuLevel != tuner.getCpu()) {
            cpuLevel = tuner.getCpu();
            processor.setCpuLevel(cpuLevel);
        }
    }
    private volatile int amplificationDb = 0;
    private volatile boolean silentRecovery = true;
    private volatile boolean effectsCompatibility = false;
    private volatile int sourceUid = -1;
    private int sampleRate = 48000;
    private int minimumOutputFrames;
    private int normalOutputFloorFrames;
    private int bluetoothOutputFloorFrames;
    private final AudioTimestamp captureTimestamp = new AudioTimestamp();
    private final AudioTimestamp playbackTimestamp = new AudioTimestamp();
    private final AudioRouting.OnRoutingChangedListener outputRouteListener = router -> {
        synchronized (lock) {
            if (router == audioTrack && running.get()) {
                if (consentOutput != null && !expectedRoute(audioTrack)) {
                    audioTrack.setVolume(0f);
                    pipelineFailed(generation, new IllegalStateException("Android 11 output changed"));
                    return;
                }
                configureOutputBuffer();
                if (submixSpeakerVolume != null) submixSpeakerVolume.requestRefresh();
                if (submixFallback && Build.VERSION.SDK_INT >= 31) checkFallbackOutputAfterRouting();
            }
        }
    };

    public PrivilegedAudioService() {
        // Only used by local developer probes; the worker supplies its installed package Context.
    }

    public PrivilegedAudioService(Context context) {
        this.context = context;
    }

    // In-process only. The consent token never crosses the worker control channel.
    public PrivilegedAudioService(Context context, android.media.projection.MediaProjection consent, AudioDeviceInfo output, Runnable prepareOutput) {
        this(context);
        if (Build.VERSION.SDK_INT != 30 || Process.myUid() != context.getApplicationInfo().uid)
            throw new IllegalStateException("Playback capture requires the Android 11 app");
        projection = java.util.Objects.requireNonNull(consent);
        this.consentOutput = java.util.Objects.requireNonNull(output);
        this.prepareOutput = prepareOutput;
    }

    @Override public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags)
            throws android.os.RemoteException {
        int owner = context != null ? context.getApplicationInfo().uid : Process.myUid();
        if (!WorkerProtocol.trustedController(Binder.getCallingUid(), owner, Process.myUid()))
            throw new SecurityException("Only the installed Sukut app can control audio");
        return super.onTransact(code, data, reply, flags);
    }

    @Override
    public boolean startPassthrough() {
        // AudioPolicy.checkCallingOrSelfPermission sees the controller's Binder
        // identity unless cleared, even though this process runs as shell.
        long identity = Binder.clearCallingIdentity();
        try {
            return startAsServiceIdentity();
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private boolean startAsServiceIdentity() {
        synchronized (lock) {
            if (running.get()) return true;
            if (closing || pipeline != null) {
                status = "Previous audio worker is stopping. Turn Off and On to restart.";
                return false;
            }
            if (context == null) {
                status = "Sukut worker Context is unavailable; activate it again from Windows";
                return false;
            }

            try {
                if (projection == null) HiddenApiBypass.setHiddenApiExemptions("");
                recordingRoutingEnabled.set(projection == null);
                createRoutingPipeline();
                speechOutput = false;
                if (prepareOutput != null) prepareOutput.run();
                audioRecord.startRecording();
                if (audioRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("AudioRecord did not start");
                }
                if (submixSpeakerVolume != null) submixSpeakerVolume.start();
                final AudioRecord record = audioRecord;
                final AudioTrack track = audioTrack;
                final AtomicBoolean playbackStarted = new AtomicBoolean(false);
                final long current = ++generation;
                pipeline = new BufferedAudioPipeline(processor,
                        (data, offset, count) -> record.read(data, offset, count, AudioRecord.READ_BLOCKING),
                        new BufferedAudioPipeline.Output() {
                            // Only the playback worker writes, pauses and resumes this track.
                            private boolean resting;
                            @Override public int write(byte[] data, int offset, int count) {
                                synchronized (lock) {
                                    if (!running.get() || current != generation) return -1;
                                    if (playbackStarted.compareAndSet(false, true)) {
                                        track.play();
                                        if (consentOutput != null) verifyOutput(track);
                                        configureOutputBuffer(track, record);
                                    } else if (resting) {
                                        // The paused buffer still holds its silent reserve,
                                        // so resuming keeps the configured delay and no gap.
                                        resting = false;
                                        track.play();
                                        if (consentOutput != null) verifyOutput(track);
                                    }
                                }
                                if (consentOutput != null && !expectedRoute(track)) {
                                    track.setVolume(0f);
                                    throw new IllegalStateException("Android 11 output changed");
                                }
                                int written = track.write(data, offset, count, AudioTrack.WRITE_BLOCKING);
                                // Keep only a yes/no health flag for this route. No samples are retained.
                                if (projection != null && !speechOutput) {
                                    for (int i = offset + 1; i < offset + written; i += 2) {
                                        if (data[i] > 0 || data[i] < -1) {
                                            speechOutput = true;
                                            break;
                                        }
                                    }
                                }
                                return written;
                            }
                            @Override public void standby() {
                                synchronized (lock) {
                                    if (!running.get() || current != generation || resting || !playbackStarted.get()) return;
                                    resting = true;
                                    track.pause();
                                }
                            }
                        },
                        problem -> pipelineFailed(current, problem),
                        () -> Process.setThreadPriority(submixFallback ? Process.THREAD_PRIORITY_URGENT_AUDIO : Process.THREAD_PRIORITY_AUDIO),
                        1, BuildConfig.ENGINE_RUNTIME);
                running.set(true);
                status = runningStatus();
                pipeline.start();
                return true;
            } catch (Throwable t) {
                status = "Routing failed: " + concise(t);
                Log.e("CleanWaveAudio", "Could not start Sukut audio route", t);
                releaseUnstartedPipeline();
                return false;
            }
        }
    }

    @Override
    public void stopProcessing() {
        long identity = Binder.clearCallingIdentity();
        try {
            stopAsServiceIdentity();
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private void stopAsServiceIdentity() {
        // The endpoint survives Off. Drop the old controller's callback so its
        // stopped foreground service can be collected in the app process.
        synchronized (lock) { routeObserver = null; }
        shutdown(true, -1);
    }

    @Override public void stopForRestart() {
        long identity=Binder.clearCallingIdentity();
        try{shutdown(true,-1,true);}finally{Binder.restoreCallingIdentity(identity);}
    }

    private void shutdown(boolean clearStatus, long expectedGeneration) {
        shutdown(clearStatus,expectedGeneration,false);
    }
    private void shutdown(boolean clearStatus, long expectedGeneration, boolean preserveRecordingRoute) {
        BufferedAudioPipeline stopped;
        ScreenRecordingRouter restoreRecording=null;
        boolean alreadyClosing;
        synchronized (lock) {
            // A delayed failure cleanup must never tear down a later route.
            if (expectedGeneration >= 0 && expectedGeneration != generation) return;
            // Explicit OFF must detach the recording hook even if an earlier
            // internal restart/failure is already waiting for inference to end.
            if(!preserveRecordingRoute){
                recordingRoutingEnabled.set(false);
                restoreRecording=recordingRouter;recordingRouter=null;
            }
            alreadyClosing=closing;
            if(!alreadyClosing){
            closing = true;
            running.set(false);
            stopped = pipeline;
            if (stopped != null) stopped.close();
            if (submixSpeakerVolume != null) {
                submixSpeakerVolume.freeze();
                // Silence the processed output before media returns to the speaker.
                try { audioTrack.pause(); } catch (Throwable ignored) { }
            }
            if (audioRecord != null) {
                try { audioRecord.stop(); } catch (Throwable ignored) { }
            }
            if (audioTrack != null) {
                try { audioTrack.pause(); } catch (Throwable ignored) { }
                try { audioTrack.flush(); } catch (Throwable ignored) { }
            }
            finishSubmixSpeakerVolume(clearStatus);
            // Restore normal media immediately, before waiting for native inference.
            unregisterPolicy();
            }
            stopped=pipeline;
        }
        if(restoreRecording!=null)restoreRecording.close();
        if(alreadyClosing)return;
        boolean ended = true;
        if (stopped != null) {
            try { ended = stopped.awaitStopped(2500); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); ended = false; }
        }
        synchronized (lock) {
            releaseAudioObjects();
            // The inference thread closes its own model, never during session.run.
            if (stopped == null && processor != null) {
                try { processor.close(); } catch (Throwable ignored) { }
            }
            processor = null;
            pipeline = null;
            closing = !ended;
            if (!ended) status = "Audio worker is still stopping. Deactivate and activate Sukut again from Windows.";
            else if (clearStatus) status = "Off";
        }
        // An idle worker allocates almost nothing, so no collection would run and the
        // released model buffer, interpreter wrappers and DSP tables would stay
        // resident until the next Start. Collect once at Off, outside the lock, then
        // let the native allocator return the freed pages (measured: 48 MB).
        if (ended && !preserveRecordingRoute) {
            System.gc();
            System.runFinalization();
            WorkerMemory.purge();
        }
    }

    @Override
    public boolean isRunning() {
        BufferedAudioPipeline current = pipeline;
        return running.get() && current != null && current.isActive();
    }

    @Override
    public String getStatus() {
        MusicRemovalProcessor current = processor;
        if (running.get() && current != null) return liveStatus(current);
        return status;
    }

    @Override
    public String getIdentity() {
        return "pid=" + Process.myPid() + ", uid=" + Process.myUid();
    }

    @Override
    public void setMusicReduction(int percent) {
        musicReduction = Math.max(0, Math.min(100, percent));
        synchronized (lock) {
            if (processor != null) processor.setReduction(musicReduction);
        }
    }

    @Override public void setProcessingMode(int mode) {
        if (running.get()) throw new IllegalStateException("Stop audio before changing voice type");
        processingMode = mode == MusicRemovalProcessor.SINGING ? MusicRemovalProcessor.SINGING : MusicRemovalProcessor.DIALOGUE;
    }

    @Override public void setVoiceBoost(int db) {
        voiceBoost = Math.max(0, Math.min(6, db));
        synchronized (lock) { if (processor != null) processor.setVoiceBoost(voiceBoost); }
    }

    @Override public void setSourceMix(int voiceDb, int musicDb, int otherDb) {
        sourceVoiceDb = Math.max(-100, Math.min(10, voiceDb));
        sourceMusicDb = Math.max(-100, Math.min(10, musicDb));
        sourceOtherDb = Math.max(-100, Math.min(10, otherDb));
        synchronized (lock) {
            if (processor != null) processor.setSourceMix(sourceVoiceDb, sourceMusicDb, sourceOtherDb);
        }
    }

    @Override public void setLowCpuMode(boolean enabled) {
        setCpuLevel(enabled ? 1 : 0);
    }

    @Override public void setCpuLevel(int level) {
        synchronized (lock) {
            cpuLevel = Math.max(0, Math.min(3, level));
            if (processor != null) processor.setCpuLevel(cpuLevel);
        }
    }

    @Override public void setPlaybackOptions(int buffering, int amplification, boolean silent, boolean effects, int uid) {
        synchronized (lock) {
            if (uid < -1 || uid == Process.myUid()) throw new IllegalArgumentException("Selected source app is unavailable; choose it again in Advanced settings");
            int profile = Math.max(0, Math.min(3, buffering));
            if (running.get() && smartMode) profile = bufferingProfile;
            if (running.get() && (profile != bufferingProfile || effects != effectsCompatibility || uid != sourceUid))
                throw new IllegalStateException("Stop audio before changing buffering or effects compatibility");
            bufferingProfile = profile;
            amplificationDb = Math.max(0, Math.min(CleanerPrefs.MAX_AMPLIFICATION_DB, amplification));
            silentRecovery = silent;
            effectsCompatibility = effects;
            sourceUid = uid;
            if (processor != null) {
                processor.setAmplification(amplificationDb);
                processor.setSilentRecovery(silentRecovery);
                processor.setBuffering(creditProfile());
            }
        }
    }
    /** The engine's overload credit: the user's buffering, or the larger fallback-route credit. */
    private int creditProfile() { return submixFallback ? 4 : bufferingProfile; }

    @Override
    public String[] getHealthSnapshot() {
        final boolean screenOff = screenOffSnapshot();
        synchronized (lock) {
            if (processor != null) processor.setScreenOff(screenOff);
            // Query PowerManager outside the lock shared by playback. The local
            // status/metrics still describe one consistent route generation.
            String metrics = processingMetricsLocked();
            tunePlayback(metrics);
            return new String[]{Boolean.toString(isRunning()), getStatus(), metrics};
        }
    }

    @Override
    public String getProcessingMetrics() {
        final boolean screenOff = screenOffSnapshot();
        synchronized (lock) {
            if (processor != null) processor.setScreenOff(screenOff);
            return processingMetricsLocked();
        }
    }

    private String processingMetricsLocked() {
            if(recordingRouter!=null && recordingRoutingEnabled.get())recordingRouter.requestRefresh();
            if (processor == null) return "AI engine is stopped";
            if (running.get()) status = liveStatus(processor);
            return processor.metrics() + (audioTrack == null ? "" : "; output_underruns=" + audioTrack.getUnderrunCount()
                    + "; queue_frames=" + audioTrack.getBufferSizeInFrames())
                    + (audioTrack == null ? "" : "; output_capacity_frames=" + audioTrack.getBufferCapacityInFrames()
                    + "; output_performance_mode=" + audioTrack.getPerformanceMode())
                    + (audioTrack == null ? "" : "; routed_output_type=" + deviceType(audioTrack.getRoutedDevice())
                    + "; preferred_output_type=" + deviceType(audioTrack.getPreferredDevice())
                    + "; rendered_frames=" + Integer.toUnsignedLong(audioTrack.getPlaybackHeadPosition()))
                    + (audioRecord == null ? "" : "; capture_capacity_frames=" + audioRecord.getBufferSizeInFrames())
                    + (audioRecord == null ? "" : "; capture_input_type=" + deviceType(audioRecord.getRoutedDevice()))
                    + (pipeline == null ? "" : pipeline.queueMetrics())
                    + "; smart=" + smartMode + "; buffering=" + bufferingProfile + "; amplification_db=" + amplificationDb
                    + "; silent_recovery=" + silentRecovery + "; effects_compatibility=" + effectsCompatibility
                    + "; recording_capture=" + (recordingExcluded?"output_excluded":recordingRouter==null?"idle":recordingRouter.status())
                    + "; route=" + (projection != null ? "consented_playback" : submixFallback ? "submix_fallback" : "policy")
                    + (projection == null ? "" : "; speech_output=" + speechOutput)
                    + timingMetrics();
    }

    private static int deviceType(AudioDeviceInfo device) {
        return device == null ? AudioDeviceInfo.TYPE_UNKNOWN : device.getType();
    }

    @TargetApi(31)
    private void checkFallbackOutputAfterRouting() {
        if (deviceType(audioTrack.getRoutedDevice()) != AudioDeviceInfo.TYPE_REMOTE_SUBMIX) return;
        final long current = generation;
        final AudioTrack track = audioTrack;
        // Allow a route change to settle before releasing a confirmed loopback.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            synchronized (lock) {
                if (current == generation && audioTrack == track && running.get()
                        && deviceType(track.getRoutedDevice()) == AudioDeviceInfo.TYPE_REMOTE_SUBMIX) {
                    pipelineFailed(current, new IllegalStateException("Processed audio returned to the capture route"));
                }
            }
        }, 750);
    }

    // Sampled only by the low-frequency health poll, never in the audio hot path.
    // This measures the capture/render timeline gap, not acoustic/Bluetooth latency.
    private String timingMetrics() {
        if (audioRecord == null || audioTrack == null) return "";
        try {
            if (audioRecord.getTimestamp(captureTimestamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                    && audioTrack.getTimestamp(playbackTimestamp)) {
                double gap = (captureTimestamp.framePosition - playbackTimestamp.framePosition) * 1000.0 / sampleRate
                        + (playbackTimestamp.nanoTime - captureTimestamp.nanoTime) / 1e6;
                return "; capture_render_gap_ms=" + gap;
            }
        } catch (RuntimeException ignored) { }
        return "; capture_render_gap_ms=unavailable";
    }

    static final String STANDBY_STATUS = "Standby: nothing is playing";

    private String liveStatus(MusicRemovalProcessor current) {
        if (current.isBypassed()) return "AI temporarily bypassed while the device is busy; automatic recovery is active.";
        return current.isStandby() ? STANDBY_STATUS : runningStatus();
    }

    private String runningStatus() {
        if (BuildConfig.ENGINE_RUNTIME) return "audio separation is active";
        return processingMode == MusicRemovalProcessor.SINGING
                ? "Singing music removal is running (buffered)" : "Dialogue music removal is running";
    }
    private boolean screenOffSnapshot() {
        // Called by health checks, outside the lock used by live playback.
        PowerManager current = powerManager;
        try { return current != null && !current.isInteractive(); }
        catch (RuntimeException unavailable) { return false; }
    }

    @Override
    public void destroy() {
        stopProcessing();
        System.exit(0);
    }

    // This method runs in Sukut's shell process, which owns RECORD_AUDIO
    // and MODIFY_AUDIO_ROUTING. The controller APK never records directly.
    @SuppressLint("MissingPermission")
    private void createRoutingPipeline() throws Exception {
        // Fail before redirecting media if the local model/runtime cannot initialise.
        int previousPriority = Process.getThreadPriority(Process.myTid());
        try {
            // Native ONNX worker threads inherit the creator's scheduling priority.
            // Match the phone benchmark, then restore this Binder thread's priority.
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            processor = new MusicRemovalProcessor(context, processingMode);
        } finally { Process.setThreadPriority(previousPriority); }
        tuner = smartMode ? new SmartTuner(bufferingProfile) : null;
        processor.setReduction(musicReduction);
        processor.setVoiceBoost(voiceBoost);
        processor.setSourceMix(sourceVoiceDb, sourceMusicDb, sourceOtherDb);
        processor.setAmplification(amplificationDb);
        processor.setSilentRecovery(silentRecovery);
        processor.setBuffering(bufferingProfile);
        processor.setCpuLevel(cpuLevel);
        sampleRate = processor.getSampleRate();
        if (projection != null) {
            createConsentedPlayback();
            return;
        }
        // app_process defaults to package "android", which Android 16 rejects
        // as audio attribution for UID 2000. Use the actual shell package.
        Context audioContext = Process.myUid() == 2000
                ? context.createPackageContext("com.android.shell", 0) : context;
        if (Process.myUid() == 2000 && Build.VERSION.SDK_INT >= 31) {
            audioContext = shellAudioContext(audioContext);
        }
        final AudioFormat format = new AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build();

        Class<?> ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object ruleBuilder = HiddenApiBypass.newInstance(ruleBuilderClass);

        addUsage(ruleBuilderClass, ruleBuilder, AudioAttributes.USAGE_MEDIA);
        addUsage(ruleBuilderClass, ruleBuilder, AudioAttributes.USAGE_GAME);
        addUsage(ruleBuilderClass, ruleBuilder, AudioAttributes.USAGE_UNKNOWN);
        if (sourceUid >= 0) {
            if (sourceUid == Process.myUid()) throw new IllegalArgumentException("The audio worker cannot capture its own output");
            // A positive app-UID rule already excludes the worker. Android 16
            // rejects mixing MATCH_UID and EXCLUDE_UID in the same dimension.
            HiddenApiBypass.invoke(ruleBuilderClass, ruleBuilder,
                    "addMixRule", RULE_MATCH_UID, Integer.valueOf(sourceUid));
        } else {
            // All media: exclude the shell re-renderer to prevent feedback.
            HiddenApiBypass.invoke(ruleBuilderClass, ruleBuilder, "excludeMixRule",
                    RULE_MATCH_UID, Integer.valueOf(Process.myUid()));
        }
        Object rule = HiddenApiBypass.invoke(ruleBuilderClass, ruleBuilder, "build");

        Class<?> mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Object mixBuilder = HiddenApiBypass.newInstance(mixBuilderClass, rule);
        HiddenApiBypass.invoke(mixBuilderClass, mixBuilder, "setFormat", format);
        HiddenApiBypass.invoke(mixBuilderClass, mixBuilder, "setRouteFlags", ROUTE_FLAG_LOOP_BACK);
        audioMix = HiddenApiBypass.invoke(mixBuilderClass, mixBuilder, "build");

        Class<?> policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object policyBuilder = HiddenApiBypass.newInstance(policyBuilderClass, audioContext);
        HiddenApiBypass.invoke(policyBuilderClass, policyBuilder, "addMix", audioMix);
        audioPolicy = HiddenApiBypass.invoke(policyBuilderClass, policyBuilder, "build");

        audioManager = (AudioManager) audioContext.getSystemService(Context.AUDIO_SERVICE);
        try { powerManager = (PowerManager) audioContext.getSystemService(Context.POWER_SERVICE); }
        catch (RuntimeException unavailable) { powerManager = null; }
        // Startup has no active audio workers yet.
        processor.setScreenOff(screenOffSnapshot());
        if (audioManager == null) throw new IllegalStateException("AudioManager unavailable in Sukut worker");

        Object registerResult = HiddenApiBypass.invoke(
                AudioManager.class,
                audioManager,
                "registerAudioPolicy",
                audioPolicy
        );
        submixFallback = !(registerResult instanceof Integer) || ((Integer) registerResult) != 0;
        if (submixFallback) {
            // Nothing was registered: never unregister it. Capture the whole remote submix instead.
            Log.w("CleanWaveAudio", "registerAudioPolicy returned " + registerResult + "; using the remote submix fallback");
            audioPolicy = null;
            processor.setBuffering(creditProfile());
        }

        Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        // Equivalent to AOSP AudioPolicy.createAudioRecordSink, with an explicit
        // Context so AudioFlinger validates com.android.shell against UID 2000.
        AudioAttributes.Builder captureAttributes = new AudioAttributes.Builder();
        HiddenApiBypass.invoke(AudioAttributes.Builder.class, captureAttributes,
                "setInternalCapturePreset", MediaRecorder.AudioSource.REMOTE_SUBMIX);
        // Without the policy's address tag the record captures the whole remote submix; while
        // it records, Android sends media/game playback there instead of the speaker.
        if (!submixFallback) {
            String addressTag = (String) HiddenApiBypass.invoke(policyClass, null, "addressForTag", audioMix);
            HiddenApiBypass.invoke(AudioAttributes.Builder.class, captureAttributes, "addTag", addressTag);
        }
        // Do not request fixedVolume: AudioRecord would force STREAM_MUSIC to
        // maximum for the entire submix while recording. Respect media volume.
        AudioFormat captureFormat = new AudioFormat.Builder(format)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();
        int minRecord = AudioRecord.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        if (minRecord <= 0) throw new IllegalStateException("AudioRecord buffer size=" + minRecord);
        AudioRecord.Builder recordBuilder = new AudioRecord.Builder()
                .setAudioFormat(captureFormat).setBufferSizeInBytes(Math.max(minRecord,
                        BuildConfig.ENGINE_RUNTIME ? processor.getFirstInputFrames() * 4 : sampleRate / 5 * CHANNELS * BYTES_PER_SAMPLE));
        if (Build.VERSION.SDK_INT >= 31) {
            HiddenApiBypass.invoke(AudioRecord.Builder.class, recordBuilder, "setContext", audioContext);
        }
        HiddenApiBypass.invoke(AudioRecord.Builder.class, recordBuilder,
                "setAudioAttributes", captureAttributes.build());
        audioRecord = recordBuilder.build();
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("AudioRecord is not initialized");
        }

        int minTrack = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
        );
        int requested = Math.max(minTrack * 2, outputBufferFrames() * CHANNELS * BYTES_PER_SAMPLE * 2);
        if (BuildConfig.ENGINE_RUNTIME) {
            if (minTrack <= 0) throw new IllegalStateException("AudioTrack minimum buffer=" + minTrack);
            // Capacity need not duplicate the active reserve. Keep enough space for
            // the same normal-mixer floor and Bluetooth floor applied after routing.
            // Active buffering, effects, format and PCM are unchanged.
            int normalFloor = minTrack / (CHANNELS * BYTES_PER_SAMPLE * 2) + processor.getOutputFrames();
            requested = Math.max(minTrack, Math.max(capacityFrames(), normalFloor) * CHANNELS * BYTES_PER_SAMPLE);
        }
        AudioAttributes.Builder playbackAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC);
        if (Build.VERSION.SDK_INT >= 32) {
            playbackAttributes.setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_AUTO);
        }
        // Where a screen recorder's capture cannot be narrowed to Sukut's output, keep
        // that output out of every capture, so recordings never hold the sound twice.
        recordingExcluded = !ScreenRecordingRouter.canNarrow();
        if (recordingExcluded) playbackAttributes.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE);
        AudioTrack.Builder trackBuilder = new AudioTrack.Builder()
                .setAudioAttributes(playbackAttributes.build())
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(requested)
                // Standard media is opt-in: some OEM effects bypass fast tracks.
                // Keep the previous low-latency request for the default profile.
                .setPerformanceMode(effectsCompatibility ? AudioTrack.PERFORMANCE_MODE_NONE : AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
        // AudioTrack.Builder.setContext only exists from API 34 (AudioRecord.Builder
        // has it from 31). Calling it on Android 12-13 failed every mode (GitHub #1).
        if (Build.VERSION.SDK_INT >= 34) {
            HiddenApiBypass.invoke(AudioTrack.Builder.class, trackBuilder, "setContext", audioContext);
        }
        audioTrack = trackBuilder.build();
        // Fallback route: Sukut's output is media too and would be sent into the submix and loop
        // back. Pin it to the real speaker/headphones before play(), and again when devices change.
        if (submixFallback) {
            pinSubmixOutput();
            submixSpeakerVolume = SubmixSpeakerVolume.prepare(audioContext, audioManager, audioTrack);
        }
        // A normal effects-capable mixer can consume bursts longer than 32 ms.
        // Use a conservative device-minimum-based floor plus one inference hop.
        // Fast tracks retain the smaller floor; routing changes reapply the size.
        normalOutputFloorFrames = BuildConfig.ENGINE_RUNTIME
                && audioTrack.getPerformanceMode() != AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
                ? minTrack / (CHANNELS * BYTES_PER_SAMPLE * 2) + processor.getOutputFrames() : 0;
        bluetoothOutputFloorFrames = Math.max(normalOutputFloorFrames, minTrack / (CHANNELS * BYTES_PER_SAMPLE));
        minimumOutputFrames = normalOutputFloorFrames;
        configureOutputBuffer();
        audioTrack.addOnRoutingChangedListener(outputRouteListener,
                new Handler(Looper.getMainLooper()));
        if(recordingRouter==null && !recordingExcluded)try{recordingRouter=new ScreenRecordingRouter(audioManager,recordingRoutingEnabled::get);}
        catch(RuntimeException unavailable){Log.w("SukutRecording","Playback capture compatibility unavailable",unavailable);}
    }

    @TargetApi(30)
    @SuppressLint("MissingPermission")
    private void createConsentedPlayback() {
        audioManager = context.getSystemService(AudioManager.class);
        powerManager = context.getSystemService(PowerManager.class);
        recordingExcluded = true;
        if (sourceUid < -1) throw new IllegalStateException("Selected player unavailable");
        android.media.AudioPlaybackCaptureConfiguration.Builder capture =
                new android.media.AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN);
        if (sourceUid >= 0) capture.addMatchingUid(sourceUid);
        AudioFormat.Builder pcm = new AudioFormat.Builder().setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT);
        int input = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        int output = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (input <= 0 || output <= 0) throw new IllegalStateException("Playback format unavailable");
        audioRecord = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(capture.build())
                .setAudioFormat(pcm.setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                .setBufferSizeInBytes(Math.max(input * 2, processor.getFirstInputFrames() * 4)).build();
        normalOutputFloorFrames = output / 8 + processor.getOutputFrames();
        minimumOutputFrames = bluetoothOutputFloorFrames = normalOutputFloorFrames;
        // Speech has its own volume. Do not enter call mode or change call volume.
        // The output is excluded both by usage and capture policy.
        audioTrack = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
                .setAudioFormat(pcm.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(Math.max(output * 2, capacityFrames() * 4)).build();
        if (!audioTrack.setPreferredDevice(consentOutput) || audioTrack.setVolume(0f) != AudioTrack.SUCCESS)
            throw new IllegalStateException("Android 11 output unavailable");
        configureOutputBuffer();
        audioTrack.addOnRoutingChangedListener(outputRouteListener, new Handler(Looper.getMainLooper()));
    }

    private boolean expectedRoute(AudioTrack track) {
        AudioDeviceInfo actual = track.getRoutedDevice();
        return actual != null && actual.getId() == consentOutput.getId();
    }

    // A preferred device is only a request. Validate Android's actual route with
    // silence before writing any processed speech, including after standby.
    private void verifyOutput(AudioTrack track) {
        track.setVolume(0f);
        track.write(new byte[1920], 0, 1920, AudioTrack.WRITE_NON_BLOCKING);
        for (int i = 0; i < 20 && !expectedRoute(track); i++) android.os.SystemClock.sleep(20);
        if (!expectedRoute(track) || track.setVolume(0.35f) != AudioTrack.SUCCESS)
            throw new IllegalStateException("Android 11 output unavailable");
    }

    private void configureOutputBuffer() {
        if (audioTrack != null && audioRecord != null) configureOutputBuffer(audioTrack, audioRecord);
    }

    @Override public void setOutputRouteListener(IOutputRouteListener listener) {
        synchronized (lock) {
            routeObserver = listener;
            reportOutputRoute();
        }
    }

    // The SDK's device-type IntDef omits TYPE_UNKNOWN, although an unrouted
    // AudioTrack can return it. Ignore that state instead of treating it as BT loss.
    @SuppressLint("WrongConstant")
    private void reportOutputRoute() {
        if (routeObserver == null || audioTrack == null) return;
        AudioDeviceInfo device = audioTrack.getRoutedDevice();
        // A rebuilding track is temporarily unrouted; this is not a disconnect.
        if (device == null || device.getType() == AudioDeviceInfo.TYPE_UNKNOWN) return;
        try { routeObserver.onOutputRouteChanged(device.getId(), device.getType()); }
        catch (android.os.RemoteException unavailable) { routeObserver = null; }
    }

    private int capacityFrames() {
        // Reserve space only. configureOutputBuffer selects the actual startup latency.
        return smartMode ? Math.max(outputBufferFrames(), 1536 + 3 * 1920) : outputBufferFrames();
    }

    private int outputBufferFrames() {
        if (BuildConfig.ENGINE_RUNTIME) return Math.max(minimumOutputFrames, 1536 + bufferingProfile * 1920);
        return processingMode == MusicRemovalProcessor.SINGING ? sampleRate / 5 : 1536;
    }

    private void configureOutputBuffer(AudioTrack track, AudioRecord record) {
        if (BuildConfig.ENGINE_RUNTIME) {
            AudioDeviceInfo device = track.getRoutedDevice();
            int type = device == null ? -1 : device.getType();
            boolean bluetooth = type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    || type == AudioDeviceInfo.TYPE_HEARING_AID
                    || (Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER));
            minimumOutputFrames = bluetooth ? bluetoothOutputFloorFrames : normalOutputFloorFrames;
        }
        int outputFrames = track.setBufferSizeInFrames(outputBufferFrames());
        if (outputFrames <= 0) {
            throw new IllegalStateException("AudioTrack buffer resize=" + outputFrames);
        }
        if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(Math.min(outputFrames, outputBufferFrames()));
        Log.i("CleanWaveAudio", "Buffers: record=" + record.getBufferSizeInFrames()
                + " frames, output=" + outputFrames + " frames, capacity="
                + track.getBufferCapacityInFrames() + " frames");
        reportOutputRoute();
    }

    @TargetApi(31)
    private static Context shellAudioContext(Context base) {
        // createPackageContext inherits the parent app_process op package
        // ("android"). Supply the real calling process and its UID-owned package.
        AttributionSource.Builder sourceBuilder = new AttributionSource.Builder(Process.myUid())
                .setPackageName("com.android.shell");
        if (Build.VERSION.SDK_INT >= 34) sourceBuilder.setPid(Process.myPid());
        AttributionSource source = sourceBuilder.build();
        return new ContextWrapper(base) {
            @Override
            public AttributionSource getAttributionSource() {
                return source;
            }

            @Override
            public String getOpPackageName() {
                return "com.android.shell";
            }
        };
    }

    private static void addUsage(Class<?> builderClass, Object builder, int usage) throws Exception {
        AudioAttributes attributes = new AudioAttributes.Builder().setUsage(usage).build();
        HiddenApiBypass.invoke(
                builderClass,
                builder,
                "addRule",
                attributes,
                RULE_MATCH_ATTRIBUTE_USAGE
        );
    }

    private void pipelineFailed(long current, Throwable problem) {
        synchronized (lock) {
            if (current != generation || closing) return;
            status = "Audio route stopped: " + concise(problem);
            running.set(false);
        }
        // Cleanup runs separately so inference can finish and close its own model.
        new Thread(() -> shutdown(false, current), "CleanWave-Cleanup").start();
    }

    private void releaseUnstartedPipeline() {
        running.set(false);
        recordingRoutingEnabled.set(false);
        if(recordingRouter!=null){recordingRouter.close();recordingRouter=null;}
        BufferedAudioPipeline abandoned = pipeline;
        if (abandoned != null) abandoned.close();
        unregisterPolicy();
        releaseAudioObjects();
        if (abandoned == null && processor != null) {
            try { processor.close(); } catch (Throwable ignored) { }
        }
        processor = null;
        pipeline = null;
    }

    /** The device the listener actually hears: Bluetooth, then wired/USB, then the built-in speaker. */
    private AudioDeviceInfo realOutput() {
        AudioDeviceInfo best = null; int bestRank = 0;
        for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = device.getType(), rank;
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_HEARING_AID
                    || (Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER))) rank = 4;
            else if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) rank = 3;
            else if (type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_DEVICE) rank = 2;
            else if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) rank = 1;
            else continue;
            if (rank > bestRank) { best = device; bestRank = rank; }
        }
        return best;
    }
    private void pinSubmixOutput() {
        if (audioTrack == null || audioManager == null) return;
        AudioDeviceInfo device = realOutput();
        if (device != null && !audioTrack.setPreferredDevice(device))
            Log.w("CleanWaveAudio", "Could not pin the output to " + device.getType());
        if (submixOutputPin == null) {
            submixOutputPin = new AudioDeviceCallback() {
                @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { synchronized (lock) { pinSubmixOutput(); } }
                @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { synchronized (lock) { pinSubmixOutput(); } }
            };
            audioManager.registerAudioDeviceCallback(submixOutputPin, new Handler(Looper.getMainLooper()));
        }
    }

    private void finishSubmixSpeakerVolume(boolean normalStop) {
        if (submixSpeakerVolume == null) return;
        submixSpeakerVolume.finish(normalStop);
        submixSpeakerVolume = null;
    }

    private void releaseAudioObjects() {
        if (submixSpeakerVolume != null) submixSpeakerVolume.freeze();
        if (submixOutputPin != null && audioManager != null) {
            try { audioManager.unregisterAudioDeviceCallback(submixOutputPin); } catch (Throwable ignored) { }
        }
        submixOutputPin = null;
        if (audioRecord != null) {
            try { audioRecord.release(); } catch (Throwable ignored) { }
            audioRecord = null;
        }
        finishSubmixSpeakerVolume(false);
        if (audioTrack != null) {
            try { audioTrack.removeOnRoutingChangedListener(outputRouteListener); } catch (Throwable ignored) { }
            try { audioTrack.release(); } catch (Throwable ignored) { }
            audioTrack = null;
        }
    }

    private void unregisterPolicy() {
        // The fallback's output pin listens on the AudioManager cleared below.
        if (submixOutputPin != null && audioManager != null) {
            try { audioManager.unregisterAudioDeviceCallback(submixOutputPin); } catch (Throwable ignored) { }
            submixOutputPin = null;
        }
        if (audioManager != null && audioPolicy != null) {
            try {
                HiddenApiBypass.invoke(AudioManager.class, audioManager, "unregisterAudioPolicy", audioPolicy);
            } catch (Throwable ignored) { }
        }
        audioManager = null;
        powerManager = null;
        audioPolicy = null;
        audioMix = null;
    }

    private static String concise(Throwable t) {
        return WorkerErrors.concise(t);
    }
}
