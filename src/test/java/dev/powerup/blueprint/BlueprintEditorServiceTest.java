package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintEditorService;
import dev.powerup.blueprint.editor.BlueprintEditorServiceResult;
import dev.powerup.blueprint.editor.BlueprintGraphCodec;
import dev.powerup.blueprint.editor.BlueprintGraphRepository;
import dev.powerup.blueprint.editor.BlueprintGraphSnapshot;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BlueprintEditorServiceTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void repositoryRoundTripsDeterministicallyAndDetectsStaleGenerations() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintGraphRepository repository = new BlueprintGraphRepository(
                new FileStorageBackend(temporaryDirectory), registry);
        BlueprintGraph graph = BlueprintEditor.createDefault("graph-repository", registry).graph();
        BlueprintGraphSnapshot saved = repository.save(graph, 0);
        assertEquals(1, saved.revision());
        assertArrayEquals(BlueprintGraphCodec.encode(graph), BlueprintGraphCodec.encode(repository.load("graph-repository").graph()));
        BlueprintGraphSnapshot reloaded = repository.loadOrCreate("graph-repository");
        assertEquals(saved.graph(), reloaded.graph());
        assertEquals(1, reloaded.revision());
        boolean conflict = false;
        try {
            repository.save(graph, 0);
        } catch (RuntimeException error) {
            conflict = true;
        }
        assertTrue(conflict);
    }

    @Test
    void serviceRejectsStaleAndInvalidUpdatesWithoutPublishingThem() {
        BlueprintEditorService service = service();
        BlueprintGraphSnapshot opened = service.open("graph-service").snapshot();
        assertEquals(0, opened.revision());
        byte[] graph = BlueprintGraphCodec.encode(opened.graph());
        BlueprintEditorServiceResult saved = service.update("graph-service", 0, graph, "Blueprint Program", false);
        assertTrue(saved.isSuccess());
        assertTrue(saved.moduleOrEmpty().isEmpty());
        BlueprintEditorServiceResult stale = service.update("graph-service", 0, graph, "Blueprint Program", false);
        assertFalse(stale.isSuccess());
        assertEquals(BlueprintEditorService.STALE_REVISION, stale.code());
        assertEquals(1, service.snapshot("graph-service").revision());

        BlueprintGraph unknown = new BlueprintGraph(opened.graph().id(), opened.graph().version(), opened.graph().metadata(),
                List.of(new BlueprintNode(BlueprintIdentifier.of("unknown"), "powerup:unknown/node", BlueprintVersion.V1_0,
                        BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of())), List.of());
        BlueprintEditorServiceResult invalid = service.update("graph-service", 1, BlueprintGraphCodec.encode(unknown),
                "Blueprint Program", false);
        assertFalse(invalid.isSuccess());
        assertEquals(BlueprintEditorService.INVALID_GRAPH, invalid.code());
        assertEquals(1, service.snapshot("graph-service").revision());
    }

    @Test
    void incompleteDraftCanBeSavedButCannotBeCompiled() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintEditor editor = BlueprintEditor.empty("graph-draft", registry);
        assertTrue(editor.addNode("powerup:math/add", BlueprintPosition.of(0, 0), null).isSuccess());
        BlueprintEditorService service = service();
        BlueprintGraphSnapshot opened = service.open("graph-draft").snapshot();
        BlueprintEditorServiceResult saved = service.update("graph-draft", opened.revision(),
                BlueprintGraphCodec.encode(editor.graph()), "Draft", false);
        assertTrue(saved.isSuccess(), saved.diagnostics().toString());
        assertTrue(saved.snapshot().diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals(BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING)));
        BlueprintEditorServiceResult compiled = service.update("graph-draft", saved.snapshot().revision(),
                BlueprintGraphCodec.encode(editor.graph()), "Draft", true);
        assertFalse(compiled.isSuccess());
        assertEquals(1, service.snapshot("graph-draft").revision());
    }

    @Test
    void explicitCompileProducesVerifiablePbcAndDoesNotAutoStart() {
        BlueprintEditorService service = service();
        BlueprintGraphSnapshot opened = service.open("graph-compile").snapshot();
        BlueprintEditorServiceResult result = service.update("graph-compile", opened.revision(),
                BlueprintGraphCodec.encode(opened.graph()), "Compiled Blueprint", true);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.moduleOrEmpty().isPresent());
        assertTrue(PbcVerifier.verify(result.moduleOrEmpty().orElseThrow()).isValid());
        assertEquals(1, service.snapshot("graph-compile").revision());
    }

    @Test
    void corruptStoredGraphReturnsStructuredOpenFailure() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        FileStorageBackend storage = new FileStorageBackend(temporaryDirectory);
        BlueprintGraphRepository repository = new BlueprintGraphRepository(storage, registry);
        storage.write(repository.identifier("graph-corrupt"), new byte[]{1, 2, 3, 4});
        BlueprintEditorService service = new BlueprintEditorService(repository, registry);
        BlueprintEditorServiceResult result = service.open("graph-corrupt");
        assertFalse(result.isSuccess());
        assertEquals("OPEN_FAILED", result.code());
        assertFalse(result.diagnostics().isEmpty());
        assertEquals(0, result.snapshot().revision());
    }

    @Test
    void codecRejectsUnsupportedVersionsAndOversizedRecords() {
        byte[] encoded = BlueprintGraphCodec.encode(BlueprintEditor.createDefault("graph-version",
                BlueprintNodeRegistry.withBuiltins()).graph());
        byte[] unsupported = encoded.clone();
        unsupported[4] = 9;
        assertFalse(BlueprintGraphCodec.tryDecode(unsupported).isSuccess());
        assertFalse(BlueprintGraphCodec.tryDecode(new byte[16_001]).isSuccess());
    }

    private BlueprintEditorService service() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        return new BlueprintEditorService(new BlueprintGraphRepository(new FileStorageBackend(temporaryDirectory), registry),
                registry);
    }
}
