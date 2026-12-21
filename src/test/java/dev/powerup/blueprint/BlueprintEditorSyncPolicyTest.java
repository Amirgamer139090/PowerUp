package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.powerup.blueprint.editor.BlueprintEditorSyncPolicy;
import dev.powerup.blueprint.editor.BlueprintEditorSyncPolicy.Action;
import org.junit.jupiter.api.Test;

class BlueprintEditorSyncPolicyTest {
    @Test
    void staleSnapshotsAreIgnoredEvenWhenReplacementWasRequested() {
        assertEquals(Action.IGNORE_STALE, BlueprintEditorSyncPolicy.evaluate(8, 7, false, false, true));
        assertEquals(Action.IGNORE_STALE, BlueprintEditorSyncPolicy.evaluate(8, 7, true, true, false));
    }

    @Test
    void cleanDraftsReplaceAndEqualGraphsMarkSaved() {
        assertEquals(Action.REPLACE, BlueprintEditorSyncPolicy.evaluate(3, 4, false, false, false));
        assertEquals(Action.MARK_SAVED, BlueprintEditorSyncPolicy.evaluate(3, 4, true, true, false));
        assertEquals(Action.MARK_SAVED, BlueprintEditorSyncPolicy.evaluate(3, 3, false, true, false));
    }

    @Test
    void differingDirtyDraftsSurviveUntilExplicitReload() {
        assertEquals(Action.PRESERVE_DRAFT, BlueprintEditorSyncPolicy.evaluate(3, 4, true, false, false));
        assertEquals(Action.REPLACE, BlueprintEditorSyncPolicy.evaluate(3, 4, true, false, true));
    }
}
