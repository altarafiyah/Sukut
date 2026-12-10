package com.osama.cleanwave;

/** State of a temporary speaker override. Negative return values mean no write is needed. */
final class SubmixVolumeLevels {
    private final int originalSpeaker;
    private final int originalMedia;
    private final int maximum;
    private int lastMedia = -1;
    private int lastWritten = -1;
    private boolean changed;
    private boolean reapply;

    SubmixVolumeLevels(int originalSpeaker, int originalMedia, int maximum) {
        this.originalSpeaker = originalSpeaker;
        this.originalMedia = originalMedia;
        this.maximum = maximum;
    }

    int initialSubmixIndex(int media) {
        return valid(media) ? Math.min(originalMedia, media) : -1;
    }

    boolean started() { return lastMedia >= 0; }

    void startedAt(int media) {
        if (valid(media)) lastMedia = media;
    }

    int nextSpeakerIndex(int media) {
        return valid(media) && (media != lastMedia || reapply) ? media : -1;
    }

    void observed(int media) {
        changed |= media != lastMedia;
        lastMedia = media;
        reapply = false;
    }

    void applied(int speaker) { lastWritten = speaker; }

    boolean hasOverride() { return lastWritten >= 0; }

    int restoreIndex(int speaker, boolean speakerIsInactive) {
        if (!hasOverride() || speaker != lastWritten || originalSpeaker == speaker) return -1;
        return speakerIsInactive || originalSpeaker < speaker ? originalSpeaker : -1;
    }

    void released() {
        lastWritten = -1;
        reapply = changed;
    }

    int handoffIndex(int currentMedia) {
        return changed && (currentMedia == originalMedia || currentMedia == lastMedia) ? lastMedia : -1;
    }

    private boolean valid(int index) { return index >= 0 && index <= maximum; }
}
