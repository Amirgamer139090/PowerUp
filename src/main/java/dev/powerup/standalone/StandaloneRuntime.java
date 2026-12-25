package dev.powerup.standalone;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class StandaloneRuntime implements AutoCloseable {
    private final RuntimeConfiguration configuration;
    private final Map<Long, RuntimeSession> sessions = new LinkedHashMap<>();
    private long nextSessionId = 1;
    private boolean closed;

    public StandaloneRuntime(RuntimeConfiguration configuration) {
        this.configuration = Objects.requireNonNull(configuration, "configuration");
    }

    public StandaloneRuntime() {
        this(RuntimeConfiguration.defaults());
    }

    public static StandaloneRuntime create() {
        return new StandaloneRuntime();
    }

    public static StandaloneRuntime create(RuntimeConfiguration configuration) {
        return new StandaloneRuntime(configuration);
    }

    public static StandaloneRuntime create(RuntimeLimits limits) {
        return new StandaloneRuntime(RuntimeConfiguration.builder().limits(limits).build());
    }

    public RuntimeConfiguration configuration() {
        return configuration;
    }

    public RuntimeSession createSession(ProgramSource program) {
        return createSession(program, List.of());
    }

    public RuntimeSession session(ProgramSource program) {
        return createSession(program);
    }

    public RuntimeSession load(ProgramSource program) {
        return createSession(program);
    }

    public RuntimeSession createSession(ProgramSource program, List<ProgramSource> additionalModules) {
        ensureOpen();
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(additionalModules, "additionalModules");
        if (sessions.size() >= configuration.limits().maxSessions()) {
            throw new IllegalStateException("Standalone session limit reached");
        }
        if (nextSessionId <= 0) {
            throw new IllegalStateException("Standalone session identifier space exhausted");
        }
        long id = nextSessionId++;
        RuntimeSession session = RuntimeSession.create(this, id, program, additionalModules);
        sessions.put(id, session);
        return session;
    }

    public RuntimeResult execute(ProgramSource program) {
        RuntimeSession session = createSession(program);
        try {
            return session.run();
        } finally {
            session.close();
        }
    }

    public RuntimeResult run(ProgramSource program) {
        return execute(program);
    }

    public RuntimeResult executeSource(String moduleName, String source) {
        return execute(ProgramSource.source(moduleName, source));
    }

    public RuntimeResult executePbc(String moduleName, byte[] pbc) {
        return execute(ProgramSource.pbc(moduleName, pbc));
    }

    public int sessionCount() {
        return sessions.size();
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        RuntimeException failure = null;
        for (RuntimeSession session : new ArrayList<>(sessions.values())) {
            try {
                session.close();
            } catch (RuntimeException error) {
                if (failure == null) {
                    failure = error;
                } else {
                    failure.addSuppressed(error);
                }
            }
        }
        sessions.clear();
        if (configuration.closeHostServices()) {
            try {
                configuration.hostServices().close();
            } catch (RuntimeException error) {
                if (failure == null) {
                    failure = error;
                } else {
                    failure.addSuppressed(error);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Standalone runtime is closed");
        }
    }

    void sessionClosed(RuntimeSession session) {
        sessions.remove(session.id(), session);
    }
}
