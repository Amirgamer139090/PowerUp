# OS installation and multi-boot

> Proposed transactional installation and independent OS volumes.

```mermaid
flowchart LR
  A[Validate candidate package, PBC, dependencies and hardware] --> B{Authorized and compatible?}
  B -- No --> Z[Reject; preserve active installation]
  B -- Yes --> C[Stage candidate in inactive slot or volume]
  C --> D[Read back and verify staged records]
  D --> E{Verification passes?}
  E -- No --> Z
  E -- Yes --> F[Atomically publish active/catalog descriptor]
  F --> G[Boot selected entry]
  subgraph Volumes["Independent persistent volumes"]
    V1[OS volume A: kernel, drivers, services]
    V2[OS volume B: kernel, drivers, services]
    VR[Recovery images]
    VD[Shared data with explicit per-OS policy]
  end
  G --> V1
  G -. alternate boot entry .-> V2
  F -. recovery reference .-> VR
  V1 -. optional shared mount .-> VD
  V2 -. optional shared mount .-> VD
  Z --> H[Previous active descriptor remains commit point]
```

The active/catalog descriptor is the commit point. Interrupted installation never exposes a partial
active record, and each OS retains its own identity, version, drivers, services, and recovery policy.
