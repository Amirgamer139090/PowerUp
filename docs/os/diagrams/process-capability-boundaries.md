# Process and capability boundaries

> Proposed isolation model over existing host-enforced capabilities and per-computer runtime state.

```mermaid
flowchart TD
  subgraph HOST["Host root of trust"]
    CTX["DeviceExecutionContext + CapabilityProfile"]
    SCHED["Canonical Scheduler / VM / RAM accounting"]
    SERVER["Server ownership / SavedData / quotas"]
  end
  subgraph COMPUTER_A["Computer A"]
    PA["Process A / canonical task"]
    PB["Process B / canonical task"]
    KA["Power Up! kernel policy"]
    DA["Authorized drivers"]
    VA["Computer A volumes"]
  end
  subgraph COMPUTER_B["Computer B"]
    PC["Process C / separate runtime"]
    VC["Computer B volumes"]
  end
  PA -->|bounded IPC only| PB
  PA -->|authorized syscalls| KA
  KA -->|validated requests| DA
  DA -->|assigned ports and grants| CTX
  PA --> SCHED
  PB --> SCHED
  SCHED --> CTX
  CTX --> SERVER
  KA --> VA
  PA -. denied: no direct access .-> PC
  VA -. denied: cross-computer storage .-> VC
  SERVER -. per-server / per-world isolation .-> COMPUTER_B
```

Hardware capabilities, host capability grants, and OS permissions are separate. A kernel or driver
manifest cannot create a grant, and no process can access another computer's private memory, storage,
or execution context without an explicit permitted interface.
