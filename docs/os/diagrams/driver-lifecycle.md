# Driver lifecycle

> Proposed driver state machine. Every transition is validated before mutation.

```mermaid
stateDiagram-v2
  [*] --> INSTALLED
  INSTALLED --> VALIDATING: decode manifest and PBC
  VALIDATING --> READY: platform, capability, dependency and version checks pass
  VALIDATING --> INVALID: stable diagnostic; no active mutation
  READY --> LOADING: request load for discovered device
  LOADING --> INITIALIZING: bounded module load succeeds
  LOADING --> LOAD_FAILED: reject partial state
  INITIALIZING --> INITIALIZED: initialize succeeds
  INITIALIZING --> INIT_FAILED: quarantine failure
  INITIALIZED --> RUNNING: start succeeds
  INITIALIZED --> STOPPING: stop requested
  RUNNING --> STOPPING: stop or hardware invalidation
  RUNNING --> FAILED: contained driver failure
  STOPPING --> STOPPED: stop succeeds
  STOPPED --> RUNNING: explicit start
  STOPPED --> UNLOADING: dependents and calls stopped
  UNLOADING --> UNLOADED: safe module/state release
  UNLOADING --> QUARANTINED: active references remain
  FAILED --> QUARANTINED: isolate and notify dependents
  QUARANTINED --> READY: validated replacement or repair
  UNLOADED --> [*]: remove package
```

A failed driver does not automatically reset the computer. Critical boot dependencies may require
recovery boot; non-critical failures can be quarantined and replaced without a full restart.
