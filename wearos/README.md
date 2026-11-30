# Android apps

This Gradle project contains the watch app, the phone companion, and the shared protocol and UI code. Start with the [project overview](../README.md), [source build](../docs/BUILD.md), or [installation guide](SETUP.md).

| Module | Role |
| --- | --- |
| [app](app) | Runs the round PebbleOS guest, handles input and display, and bridges watch hardware |
| [phone](phone) | Connects the official Pebble app through Wear Data Layer and imports optional health history |
| [common](common) | Shared transport, health payloads, and watch settings |
| [common-ui](common-ui) | Shared theme, controls, and artwork |

Read the [runtime architecture](FULL_EMULATION.md), [health mapping](HEALTH_MAPPING.md), [sleep and timers](SESSION_EXECUTION.md), or [app compatibility notes](COMPATIBILITY.md) for implementation details.
