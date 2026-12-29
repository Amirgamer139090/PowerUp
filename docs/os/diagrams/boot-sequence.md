# Boot sequence

> Proposed boot lifecycle. Existing M26 states remain a compatibility adapter, not this complete
> guest boot implementation.

```mermaid
sequenceDiagram
  participant H as Host runtime / server
  participant F as Restricted firmware / PIOS
  participant P as Hardware platform / POST
  participant B as Bootloader
  participant L as OS loader
  participant K as Power Up! kernel
  participant S as Storage / boot catalog
  participant U as Services / user environment
  H->>F: Power available; validate firmware profile
  F->>P: Discover hardware and request POST
  P-->>F: READY / INCOMPLETE / INSUFFICIENT_INFORMATION / BLOCKED
  alt POST passed
    F->>S: Discover boot device and read catalog
    S-->>F: Valid boot entries
    F->>B: Invoke selected bootloader
    B->>S: Validate entry and load minimum components
    B->>L: Transfer to OS loader
    L->>K: Load and initialize kernel
    K->>U: Initialize services and drivers
    U-->>H: Headless user environment ready
  else firmware or POST failure
    F->>F: Enter bounded recovery state
    F->>S: Select independent recovery image
  end
```

Each arrow represents a validated handoff through the canonical runtime. No stage serializes another
stage's live VM frames or grants capabilities implicitly.
