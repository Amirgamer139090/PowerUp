# Firmware recovery

> Proposed independent recovery paths for corrupt or broken custom firmware.

```mermaid
flowchart TD
  A[Custom firmware invalid, corrupt, or boot looping] --> B{Independent recovery image valid?}
  B -- Yes --> C[Verify and run recovery firmware in restricted environment]
  C --> D[Restore known-good primary/custom image or select PIOS]
  D --> E[Atomically publish active firmware descriptor]
  E --> F[Reboot through bounded boot state machine]
  B -- No or metadata unreadable --> G{Owner-authorized emergency reflash available?}
  G -- Yes --> H[Proposed server restores future pinned default PIOS resource]
  H --> I[Preserve OS volumes and user data]
  I --> F
  G -- No --> J[Enter FAULT / RECOVERY_ERROR with bounded diagnostics]
  J --> K[Explicit host intervention required]
```

Recovery never requires the broken custom firmware or installed OS to execute normally. Emergency
reflash is host infrastructure, not a Java guest operating system.
