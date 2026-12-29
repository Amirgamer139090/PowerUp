package dev.powerup.standalone;

import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.vm.StandardLibraryModuleLoader;
import dev.powerup.runtime.vm.StorageModuleLoader;
import dev.powerup.runtime.vm.PackageModuleLoader;
import dev.powerup.runtime.vm.VmModuleLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class StandaloneModuleLoader implements VmModuleLoader {
    private final HostServices services;
    private final RuntimeLimits limits;
    private final boolean sourceMaps;
    private final Map<String, ProgramSource> sources;
    private final Map<String, PbcModule> cache = new LinkedHashMap<>();
    private final VmModuleLoader delegate;

    public StandaloneModuleLoader(HostServices services, RuntimeLimits limits, boolean sourceMaps,
                                  List<ProgramSource> programSources) {
        this.services = Objects.requireNonNull(services, "services");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.sourceMaps = sourceMaps;
        Objects.requireNonNull(programSources, "programSources");
        if (programSources.size() > limits.maxModules()) {
            throw new IllegalArgumentException("Too many initial program modules");
        }
        Map<String, ProgramSource> initial = new LinkedHashMap<>();
        for (ProgramSource source : programSources) {
            Objects.requireNonNull(source, "programSource");
            if (initial.putIfAbsent(source.moduleName(), source) != null) {
                throw new IllegalArgumentException("Duplicate program module: " + source.moduleName());
            }
        }
        this.sources = Map.copyOf(initial);
        VmModuleLoader storage = new StorageModuleLoader(services.storage());
        VmModuleLoader standard = new StandardLibraryModuleLoader(storage);
        this.delegate = new PackageModuleLoader(standard, services.packages());
    }

    @Override
    public PbcModule loadModule(String moduleName) {
        Objects.requireNonNull(moduleName, "moduleName");
        PbcModule cached = cache.get(moduleName);
        if (cached != null) {
            return cached;
        }
        if (cache.size() >= limits.maxModules()) {
            throw new IllegalStateException("Module cache limit exceeded");
        }
        ProgramSource source = sources.get(moduleName);
        if (source == null) {
            byte[] pbc = services.readModule(moduleName, ".pbc");
            if (pbc != null) {
                source = ProgramSource.pbc(moduleName, pbc);
            } else {
                byte[] sourceBytes = services.readModule(moduleName, ".pu");
                if (sourceBytes != null) {
                    source = ProgramSource.source(moduleName, decodeSource(sourceBytes));
                }
            }
        }
        final PbcModule loaded;
        if (source != null) {
            SourceCompilationResult compiled = ProgramCompiler.compile(source, limits, sourceMaps);
            if (!compiled.success()) {
                throw new IllegalArgumentException("Module '" + moduleName + "' could not be compiled or verified");
            }
            loaded = compiled.module();
        } else {
            loaded = delegate.loadModule(moduleName);
        }
        if (loaded != null) {
            cache.put(moduleName, loaded);
        }
        return loaded;
    }

    @Override
    public List<String> resolveModuleName(String requestingModule, String importedName) {
        Objects.requireNonNull(requestingModule, "requestingModule");
        Objects.requireNonNull(importedName, "importedName");
        if (!importedName.startsWith(".")) {
            return delegate.resolveModuleName(requestingModule, importedName);
        }
        int dots = 0;
        while (dots < importedName.length() && importedName.charAt(dots) == '.') {
            dots++;
        }
        String[] parts = requestingModule.split("\\.");
        int keep = Math.max(0, parts.length - dots);
        List<String> resolved = new ArrayList<>();
        for (int index = 0; index < keep; index++) {
            resolved.add(parts[index]);
        }
        String suffix = importedName.substring(dots);
        if (!suffix.isEmpty()) {
            resolved.add(suffix);
        }
        if (resolved.isEmpty()) {
            return List.of(importedName);
        }
        return List.of(String.join(".", resolved));
    }

    private static String decodeSource(byte[] bytes) {
        try {
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException error) {
            throw new IllegalArgumentException("Module source is not valid UTF-8", error);
        }
    }

    public synchronized void clearCache() {
        cache.clear();
    }
}
