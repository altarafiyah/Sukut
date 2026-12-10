package com.osama.cleanwave;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Connects the media keys to the actual speaker during untagged remote-submix capture. */
final class SubmixSpeakerVolume {
    private static final String TAG = "SukutSubmixVolume";
    private static final int MUSIC = AudioManager.STREAM_MUSIC;
    // Legacy AudioSystem device masks, distinct from AudioDeviceInfo.getType().
    private static final int SPEAKER = 0x2;
    private static final int REMOTE_SUBMIX = 0x8000;
    private static final int SETTLE_ATTEMPTS = 8;
    private static final long SETTLE_MS = 75;

    private final Context context;
    private final AudioManager audio;
    private final AudioTrack track;
    private final Class<?> audioSystem;
    private final SubmixVolumeLevels levels;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refresh;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { requestRefresh(); }
    };
    private boolean registered;
    private boolean frozen;
    private int attempts = SETTLE_ATTEMPTS;

    static SubmixSpeakerVolume prepare(Context context, AudioManager audio, AudioTrack track) {
        try {
            if (!isSpeaker(track.getPreferredDevice()) || audio.isVolumeFixed()) return null;
            if (context.checkSelfPermission(Manifest.permission.MODIFY_AUDIO_SETTINGS)
                    != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "Shell cannot adjust the speaker on this device");
                return null;
            }
            Class<?> system = Class.forName("android.media.AudioSystem");
            if (read(system, "getDevicesForStream", MUSIC) != SPEAKER) return null;
            int maximum = audio.getStreamMaxVolume(MUSIC);
            int speaker = read(system, "getStreamVolumeIndex", MUSIC, SPEAKER);
            int media = mediaIndex(audio);
            if (speaker < 0 || speaker > maximum || media < 0 || media > maximum) return null;
            // Probe the permitted device-specific setter without raising the current index.
            if (read(system, "setStreamVolumeIndexAS", MUSIC, speaker, SPEAKER) != 0) {
                Log.w(TAG, "Device-specific speaker volume is unavailable");
                return null;
            }
            return new SubmixSpeakerVolume(context, audio, track, system,
                    new SubmixVolumeLevels(speaker, media, maximum));
        } catch (Exception unavailable) {
            Log.w(TAG, "Device-specific speaker volume is unavailable", unavailable);
            return null;
        }
    }

    private SubmixSpeakerVolume(Context context, AudioManager audio, AudioTrack track,
                                Class<?> audioSystem, SubmixVolumeLevels levels) {
        this.context = context;
        this.audio = audio;
        this.track = track;
        this.audioSystem = audioSystem;
        this.levels = levels;
    }

    synchronized void start() {
        try {
            IntentFilter filter = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            filter.addAction("android.media.STREAM_MUTE_CHANGED_ACTION");
            filter.addAction("android.media.STREAM_DEVICES_CHANGED_ACTION");
            // Some Android system broadcasts come from privileged non-system UIDs.
            // Treat each broadcast as a wakeup only and read the levels from Android.
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter, null, handler);
            }
            registered = true;
            refresh();
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not watch the submix volume", unavailable);
            freeze();
        }
    }

    synchronized void requestRefresh() {
        if (frozen) return;
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    private synchronized void refresh() {
        if (frozen) return;
        try {
            AudioDeviceInfo routed = track.getRoutedDevice();
            if (routed != null && !isSpeaker(routed)) {
                restoreIfOwned(true);
                return;
            }
            if (!isSpeaker(track.getPreferredDevice())) return;
            if (devices() != REMOTE_SUBMIX) {
                if (!levels.started() && --attempts > 0) handler.postDelayed(refresh, SETTLE_MS);
                return;
            }
            int media = mediaIndex(audio);
            if (!levels.started()) {
                int initial = levels.initialSubmixIndex(media);
                if (initial < 0) return;
                if (initial < media && devices() == REMOTE_SUBMIX) audio.setStreamVolume(MUSIC, initial, 0);
                int seeded = mediaIndex(audio);
                levels.startedAt(seeded);
                if (levels.started()) Log.i(TAG, "Speaker sync ready at media index " + seeded);
                return;
            }
            int target = levels.nextSpeakerIndex(media);
            if (target < 0) return;
            int speaker = speakerIndex();
            if (speaker < 0) throw new IllegalStateException("Speaker volume is unavailable");
            if (speaker != target) {
                if (devices() != REMOTE_SUBMIX) return;
                writeSpeaker(target);
                levels.applied(target);
                Log.i(TAG, "Speaker index " + speaker + " -> " + target);
            }
            levels.observed(media);
        } catch (Exception unavailable) {
            Log.w(TAG, "Speaker volume sync stopped", unavailable);
            freeze();
            try { restoreIfOwned(false); }
            catch (Exception restoreError) { Log.w(TAG, "Could not release speaker volume override", restoreError); }
        }
    }

    synchronized void freeze() {
        frozen = true;
        handler.removeCallbacks(refresh);
        if (registered) {
            registered = false;
            try { context.unregisterReceiver(receiver); }
            catch (RuntimeException unavailable) { Log.w(TAG, "Could not detach the volume listener", unavailable); }
        }
    }

    synchronized void finish(boolean normalStop) {
        freeze();
        try {
            if (normalStop && isSpeaker(track.getPreferredDevice()) && devices() == SPEAKER) {
                int current = mediaIndex(audio);
                int target = levels.handoffIndex(current);
                if (target >= 0 && devices() == SPEAKER) {
                    // The system is back on the speaker. Persist the user's actual media-key choice.
                    if (current != target) audio.setStreamVolume(MUSIC, target, 0);
                    Log.i(TAG, "Speaker media index after stop " + mediaIndex(audio));
                }
                return;
            }
            // Only remove an increase we still own. Never turn the speaker up during failure or stop.
            restoreIfOwned(false);
        } catch (Exception unavailable) {
            Log.w(TAG, "Could not complete speaker volume handoff", unavailable);
            try { restoreIfOwned(false); }
            catch (Exception restoreError) { Log.w(TAG, "Could not release speaker volume override", restoreError); }
        }
    }

    private void restoreIfOwned(boolean speakerIsInactive) throws Exception {
        if (!levels.hasOverride()) return;
        int index = levels.restoreIndex(speakerIndex(), speakerIsInactive);
        if (index >= 0) writeSpeaker(index);
        levels.released();
    }

    private int devices() throws Exception { return read(audioSystem, "getDevicesForStream", MUSIC); }
    private int speakerIndex() throws Exception { return read(audioSystem, "getStreamVolumeIndex", MUSIC, SPEAKER); }

    private void writeSpeaker(int index) throws Exception {
        if (read(audioSystem, "setStreamVolumeIndexAS", MUSIC, index, SPEAKER) != 0) {
            throw new IllegalStateException("Android refused a speaker volume update");
        }
    }

    private static int mediaIndex(AudioManager audio) {
        return audio.isStreamMute(MUSIC) ? 0 : audio.getStreamVolume(MUSIC);
    }

    private static boolean isSpeaker(AudioDeviceInfo device) {
        return device != null && device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
    }

    private static int read(Class<?> system, String method, Object... args) throws Exception {
        return (Integer) HiddenApiBypass.invoke(system, null, method, args);
    }
}
