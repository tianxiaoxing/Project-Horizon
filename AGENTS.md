# Rules

- Comments should be rare, factual, and explain only non-obvious external constraints or business invariants.

# Working on the device

- `dd-lab-build` builds committed changes only. If the build requires a new commit, review its contents, preserve unrelated work, and start the build after the commit succeeds. Use the configured Git author identity. If it is missing, use the verified GitHub account name and noreply address for this repository.
- If `dd-lab-build` says "could not read DroidDeck's state", run `adb devices` and check `$ADB_SERIAL`. The loopback port can change whenever wireless debugging is toggled. Ask the user to enable debugging if it is off and required.
- A build that "did not start" can be adb, not the app. Read `~/.cache/dd-lab-build.json` and `.log` for the real reason; they can be stale from an earlier build, so compare their times with `date`.
- Follow `dd-lab-build` output with the tools available in the current shell. For long builds, run it in the background so the user can keep interacting.
- The build restarts DroidDeck and ends your process. A turn that ends this way is not a failure.
