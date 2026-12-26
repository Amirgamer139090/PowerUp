# Layered architecture

> Proposed OS layers over existing host, runtime, hardware, and storage foundations.

```mermaid
flowchart LR
  subgraph HOST["Existing host infrastructure"]
    SERVER["NeoForge server / SavedData / owner checks"]
    RUNTIME["ComputerRuntime + Scheduler + VM"]
    PROFILE["RuntimeHardwareProfile / HardwareExecutionProfile"]
    STORAGE["StorageBackend / VFS / PackageManager"]
  end
  subgraph GUEST["Proposed Power Up! guest OS ecosystem"]
    FW["Restricted firmware / PIOS"]
    BL["Bootloader + boot catalog"]
    KL["OS loader"]
    K["Power Up! kernel"]
    DRV["Standard / custom / advanced drivers"]
    SVC["Services / shell / applications"]
    GUI["Optional future GUI layer"]
  end
  subgraph HW["Existing hardware and peripherals"]
    MODELS["HardwareModel / instance registry"]
    PLAT["Desktop and device platforms"]
    PORTS["Host ports / peripheral connections"]
  end
  SERVER --> RUNTIME
  RUNTIME --> PROFILE
  RUNTIME --> STORAGE
  PROFILE --> FW
  FW --> BL --> KL --> K --> DRV --> SVC
  K --> GUI
  PLAT --> PROFILE
  MODELS --> PLAT
  PORTS --> DRV
  STORAGE --> FW
  STORAGE --> BL
  STORAGE --> K
  STORAGE --> SVC
  K -. narrow host syscall bridge .-> RUNTIME
  DRV -. authorized device bindings .-> PORTS
```

The guest layers are proposals. The host layers and hardware/storage APIs are the audited existing
foundations. No second VM, scheduler, compiler, hardware registry, or storage engine is shown.
