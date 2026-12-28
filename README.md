# appcloner-origin-probe

Runtime probe (GitHub x86_64 AVD) that runs the **original** App Cloner 4.0.10 under instrumentation to
trace its signer / anti-tamper flow so the clone can neutralize exactly those sites.

- The hook (`hook/bypass-trace.js`) spoofs the emulator fingerprint (props / files / telephony / `Build`)
  so the anti-emulator predicate reads "real device", traces the signer-check sites
  (`getPackageInfo`, `Signature.toByteArray`, `Arrays.equals`, `ApkSignatureSchemeV3Verifier.verify`,
  reflective `Method.invoke`, thread spawns), and force-passes the compare.
- Logs auto-upload to a private collector and are also uploaded as a workflow artifact (`frida.out`,
  `logcat.txt`, `tombstones/`).
- The original APK is fetched at run time from the project host — **not committed**. **No APK is built here.**

Honest limit: QEMU timing / sensor / anti-virtual-container checks are not spoofable from a hook; if the
app still self-terminates, the captured log names the last check seen, which points the redroid fallback.

Trigger: Actions → `appcloner-origin-probe` → Run workflow.
