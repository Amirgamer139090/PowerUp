package dev.powerup.runtime.vm;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.DictionaryEntry;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.MemoryError;
import dev.powerup.runtime.RangeValue;
import dev.powerup.runtime.RuntimeError;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcDiagnostic;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class VirtualMachine {
    private VirtualMachine() {
    }

    public static VmExecutionResult execute(PbcModule module) {
        return execute(module, VmExecutionProfile.defaults());
    }

    public static VmExecutionResult execute(PbcModule module, VmExecutionProfile profile) {
        return executeRequest(module, profile, null, null, null);
    }

    public static VmExecutionResult execute(PbcModule module, VmExecutionProfile profile, VmOutput output) {
        return executeRequest(module, profile, null, null, output);
    }

    public static VmExecutionResult executeFunction(PbcModule module, String functionName,
                                                     List<Value> arguments) {
        return executeFunction(module, functionName, arguments, VmExecutionProfile.defaults());
    }

    public static VmExecutionResult executeFunction(PbcModule module, String functionName,
                                                     List<Value> arguments, VmExecutionProfile profile) {
        return executeFunction(module, functionName, arguments, profile, null);
    }

    public static VmExecutionResult executeFunction(PbcModule module, String functionName,
                                                     List<Value> arguments, VmExecutionProfile profile,
                                                     VmOutput output) {
        Objects.requireNonNull(functionName, "functionName");
        Objects.requireNonNull(arguments, "arguments");
        return executeRequest(module, profile, functionName, arguments, output);
    }

    public static VmSessionCreationResult createSession(PbcModule module, VmExecutionProfile profile) {
        return createSession(module, profile, null, null, null);
    }

    public static VmSessionCreationResult createSession(PbcModule module, VmExecutionProfile profile,
                                                        String functionName, List<Value> arguments) {
        return createSession(module, profile, functionName, arguments, null);
    }

    public static VmSessionCreationResult createSession(PbcModule module, VmExecutionProfile profile,
                                                        String functionName, List<Value> arguments,
                                                        VmDeviceBridge deviceBridge) {
        return createSession(module, profile, functionName, arguments, deviceBridge, null);
    }

    public static VmSessionCreationResult createSession(PbcModule module, VmExecutionProfile profile,
                                                        String functionName, List<Value> arguments,
                                                        VmDeviceBridge deviceBridge, VmOutput output) {
        return createSession(module, profile, functionName, arguments, deviceBridge, output, null);
    }

    public static VmSessionCreationResult createSession(PbcModule module, VmExecutionProfile profile,
                                                        String functionName, List<Value> arguments,
                                                        VmDeviceBridge deviceBridge, VmOutput output,
                                                        VmModuleLoader moduleLoader,
                                                        NativeModuleRegistry nativeRegistry) {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(profile, "profile");
        if (functionName != null) {
            Objects.requireNonNull(functionName, "functionName");
            Objects.requireNonNull(arguments, "arguments");
        } else if (arguments != null) {
            throw new IllegalArgumentException("Function arguments require a function name");
        }
        PbcVerificationResult verification = PbcVerifier.verify(module, profile.verificationProfile());
        if (!verification.isValid()) {
            return VmSessionCreationResult.failure(verification.diagnostics().stream()
                    .map(VirtualMachine::diagnostic).toList());
        }
        try {
            validateArguments(arguments, profile);
            VmExecutionContext context = new VmExecutionContext(module, profile, functionName, arguments, true,
                    deviceBridge, output);
            if (moduleLoader != null) {
                context.setModuleLoader(moduleLoader);
            }
            context.setNativeRegistry(nativeRegistry);
            return VmSessionCreationResult.success(new VmExecutionSession(context));
        } catch (VmFailure failure) {
            return VmSessionCreationResult.failure(List.of(failure.diagnostic()));
        } catch (MemoryError error) {
            return VmSessionCreationResult.failure(List.of(
                    new VmDiagnostic("MEMORY_LIMIT_EXCEEDED", message(error), -1, -1)));
        } catch (RuntimeError error) {
            return VmSessionCreationResult.failure(List.of(
                    new VmDiagnostic(runtimeCode(error), message(error), -1, -1)));
        } catch (RuntimeException error) {
            return VmSessionCreationResult.failure(List.of(new VmDiagnostic("INTERNAL_ERROR",
                    "Internal VM failure: " + error.getClass().getSimpleName(), -1, -1)));
        }
    }

    public static VmSessionCreationResult createSession(PbcModule module, VmExecutionProfile profile,
                                                        String functionName, List<Value> arguments,
                                                        VmDeviceBridge deviceBridge, VmOutput output,
                                                        VmModuleLoader moduleLoader) {
        return createSession(module, profile, functionName, arguments, deviceBridge, output, moduleLoader,
                NativeRegistries.createDefault());
    }

    public static VmSessionCreationResult restoreSession(PbcModule module, VmExecutionProfile profile,
                                                         byte[] checkpoint, VmCheckpointProfile checkpointProfile) {
        return restoreSession(module, profile, checkpoint, checkpointProfile, null);
    }

    public static VmSessionCreationResult restoreSession(PbcModule module, VmExecutionProfile profile,
                                                         byte[] checkpoint, VmCheckpointProfile checkpointProfile,
                                                         VmDeviceBridge deviceBridge) {
        return restoreSession(module, profile, checkpoint, checkpointProfile, deviceBridge, null);
    }

    public static VmSessionCreationResult restoreSession(PbcModule module, VmExecutionProfile profile,
                                                         byte[] checkpoint, VmCheckpointProfile checkpointProfile,
                                                         VmDeviceBridge deviceBridge, VmOutput output) {
        return VmCheckpointCodec.decode(checkpoint, module, profile, checkpointProfile, deviceBridge, output);
    }

    public static VmSessionCreationResult restoreSession(PbcModule module, VmExecutionProfile profile,
                                                         byte[] checkpoint, VmCheckpointProfile checkpointProfile,
                                                         VmDeviceBridge deviceBridge, VmOutput output,
                                                         VmModuleLoader moduleLoader, NativeModuleRegistry nativeRegistry) {
        return VmCheckpointCodec.decode(checkpoint, module, profile, checkpointProfile, deviceBridge, output,
                moduleLoader, nativeRegistry);
    }

    private static VmExecutionResult executeRequest(PbcModule module, VmExecutionProfile profile,
                                                     String functionName, List<Value> arguments, VmOutput output) {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(profile, "profile");
        PbcVerificationResult verification = PbcVerifier.verify(module, profile.verificationProfile());
        if (!verification.isValid()) {
            return VmExecutionResult.verificationFailure(verification.diagnostics().stream()
                    .map(VirtualMachine::diagnostic).toList());
        }
        try {
            validateArguments(arguments, profile);
            return new VmExecutionContext(module, profile, functionName, arguments, false, null, output).run();
        } catch (VmFailure failure) {
            return VmExecutionResult.failure(failure.status(), failure.diagnostic(), Map.of());
        } catch (MemoryError error) {
            return VmExecutionResult.failure(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED,
                    new VmDiagnostic("MEMORY_LIMIT_EXCEEDED", message(error), -1, -1), Map.of());
        } catch (RuntimeError error) {
            return VmExecutionResult.failure(VmExecutionStatus.FAILED,
                    new VmDiagnostic(runtimeCode(error), message(error), -1, -1), Map.of());
        } catch (RuntimeException error) {
            return VmExecutionResult.failure(VmExecutionStatus.INTERNAL_ERROR,
                    new VmDiagnostic("INTERNAL_ERROR", "Internal VM failure: "
                            + error.getClass().getSimpleName(), -1, -1), Map.of());
        }
    }

    private static void validateArguments(List<Value> arguments, VmExecutionProfile profile) {
        if (arguments != null && arguments.size() > profile.maxCallArguments()) {
            throw new VmFailure(VmExecutionStatus.FAILED,
                    new VmDiagnostic("ARGUMENT_LIMIT_EXCEEDED", "Too many host-supplied arguments", -1, -1));
        }
        if (arguments == null) {
            return;
        }
        ArrayDeque<Value> pending = new ArrayDeque<>();
        pending.addAll(arguments);
        IdentityHashMap<Value, Boolean> seen = new IdentityHashMap<>();
        while (!pending.isEmpty()) {
            Value value = pending.removeFirst();
            if (seen.put(value, Boolean.TRUE) != null) {
                continue;
            }
            if (value.resourceBytes() > profile.maxMemoryBytes()) {
                throw new MemoryError("Argument exceeds the VM logical memory budget");
            }
            if (value instanceof ListValue list) {
                if (list.size() > profile.maxCollectionElements()) {
                    throw new MemoryError("Argument list exceeds the collection limit");
                }
                pending.addAll(list.elements());
            } else if (value instanceof DictValue dictionary) {
                if (dictionary.size() > profile.maxCollectionElements()) {
                    throw new MemoryError("Argument dictionary exceeds the collection limit");
                }
                for (DictionaryEntry entry : dictionary.entries()) {
                    pending.add(entry.key());
                    pending.add(entry.value());
                }
            } else if (value instanceof RangeValue range && range.hasLengthBeyond(profile.maxCollectionElements())) {
                throw new MemoryError("Argument range exceeds the collection limit");
            }
        }
    }

    private static VmDiagnostic diagnostic(PbcDiagnostic diagnostic) {
        return new VmDiagnostic(diagnostic.code(), diagnostic.message(), diagnostic.functionId(), diagnostic.offset());
    }

    private static String runtimeCode(RuntimeError error) {
        return error.getClass().getSimpleName().replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase();
    }

    private static String message(RuntimeError error) {
        return error.getMessage() == null || error.getMessage().isBlank() ? error.getClass().getSimpleName()
                : error.getMessage();
    }
}
