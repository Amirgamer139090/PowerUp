package dev.powerup.blueprint.editor;

public final class BlueprintEditorSyncPolicy {
    public enum Action {
        REPLACE,
        MARK_SAVED,
        PRESERVE_DRAFT,
        IGNORE_STALE
    }

    private BlueprintEditorSyncPolicy() {
    }

    public static boolean isStale(long currentRevision, long incomingRevision) {
        return incomingRevision < currentRevision;
    }

    public static Action evaluate(long currentRevision, long incomingRevision, boolean dirty, boolean graphsEqual,
                                  boolean forceReplace) {
        if (isStale(currentRevision, incomingRevision)) {
            return Action.IGNORE_STALE;
        }
        if (forceReplace) {
            return Action.REPLACE;
        }
        if (graphsEqual) {
            return Action.MARK_SAVED;
        }
        return dirty ? Action.PRESERVE_DRAFT : Action.REPLACE;
    }
}
