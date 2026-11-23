# HNR host contract v1 (draft, not Horizon integration)

Implemented reference API: `IBackend.Query/Create`, immutable `ProgramDescriptor` (content SHA-256 identity), `Session.Run/Stop/Events`, typed `Fault.Code`, scoped in-memory `SaveStore`. Core has no Android UI imports. A session is single-use; recovery creates a new session. Stop is cooperative at instruction boundaries. Each interpreter has private registers and cloned image; execution is bounded to 100000 instructions. Only text is fetched. No guest load/store, host pointers or native dispatch exist.

Wire adapter proposal (not implemented): JSON envelopes `{apiVersion:1, sessionId, sequence, kind, payload}`. Use an opaque program token derived by trusted import, never accept a caller-selected save scope in a guest-facing adapter. Report capabilities individually; unknown API versions and unsupported IPC return explicit `UNSUPPORTED` errors without fallback to Linux services. Current unsupported SVC faults the session; this is not complete Horizon Result ABI emulation.

Future host interfaces, to implement behind v1 adapters:

| Interface | Contract |
|---|---|
| SurfaceHost | attach(token,width,height,generation), detach; session-owned surface, no guest pointers |
| InputHost | timestamped button/axis events, bounded queue, disconnect resets state |
| AudioHost | negotiated PCM format, bounded buffers, stop drains/releases |
| StorageHost | trusted program digest and user slot; atomic writes, quotas, no raw paths |
| EventHost | monotonic sequence, bounded ring, privacy-filtered structured events |
| BackendHost | capability query, import descriptor, create, stop, destroy; degrade explicitly |

These wire interfaces are proposals. The standalone Android backend has an in-process `SessionPort` for cooperative cancellation, current button state, frames, PCM with sample rate and channel count, and bounded pacing. Its `IpcPort` resolves checked guest memory and submits PCM. The Android backend supports separate audio ownership and playback completion semantics. Legacy MapAlias confirms a copy. AutoSelect can wait for a host playback cursor through guest event handles. A future adapter should expose these capabilities independently. The Android runtime translates both guest SVC ExitProcess and return through the Homebrew loader address into the same session result. A future adapter can use the existing result and cleanup semantics for either exit route. The Android backend also implements a private `VolumeStore` whose caller supplies the storage root. HNR resolves the program identity and validates volume snapshots. Expose file and directory capabilities independently from the fixture interpreter's single-slot save API. The original event list is bounded by its fixed lifecycle. Current SaveStore is a trusted host API, not a security boundary against a malicious host caller.

Migration deliverable is this contract only. A future Project Horizon adapter requires separate user approval. No reference, dependency, shared write location or code integration with that project exists.
