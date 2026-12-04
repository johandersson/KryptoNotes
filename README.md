# 📦 KryptoNotes - fast, secure, encrypted notes

**A lightweight, cross-platform Java application for fast note-taking with built-in protection (strong encryption) for sensitive local notes. Perfect for keeping a work log, diary, or just any kind of sensitive notes.**

KryptoNotes runs on **Windows, macOS, and Linux** and provides a simple, efficient workflow for creating timestamped log entries with encryption-first storage and practical local hardening.

***

## 🧠 Purpose

KryptoNotes is designed for **fast, uninterrupted note-taking**.

On startup, the editor is immediately focused so you can begin writing right away. After a successful unlock, focus returns to the editor when the first (entry) tab is active. Press **Ctrl+S** (or **Cmd+S** on macOS) or click **Save** to store the entry with a timestamp. The input field is then cleared automatically, allowing you to continue writing without interruption.

This workflow is optimized for rapid, continuous logging/writing a diary or just quick notes. Notes are saved with strong encryption.

***

## 🗂️ Format & Compatibility

KryptoNotes keeps the familiar `.LOG`-style workflow but uses **encrypted storage by policy**. Plaintext `.LOG` files cannot be opened directly; use a KryptoNotes encrypted file or restore an encrypted backup.

* Primary storage is encrypted (AES-GCM) when initialized
* Entry workflow, timestamps, search, and markdown rendering stay integrated in the app
* Backups preserve encrypted data format

To import, choose **Import from Backup** in Settings and select your encrypted `.enc` or `.bak.enc` file. KryptoNotes preserves unique entries and previews entries with duplicate timestamps. Choose **Overwrite Duplicates** to use the backup versions or **Merge Duplicates** to keep both versions.

You can also choose **Import unencrypted .LOG-file** in Settings to import a plain-text Notepad-style `.LOG` file into your encrypted log. The same duplicate preview applies, and after a successful import KryptoNotes offers to securely wipe the original unencrypted file.

Inspired by [the .LOG functionality in Windows Notepad](https://www.howtogeek.com/258545/how-to-use-notepad-to-create-a-dated-log-or-journal-file/), KryptoNotes extends the workflow with:

* structured entries
* advanced search and filtering
* encryption-first storage
* optional automatic backups
* markdown rendering

***

## 🔐 Security

KryptoNotes provides **strong, practical protection for locally stored data**, going beyond what most note-taking apps offer by default.

### Highlights

* **AES-256-GCM authenticated encryption**
* **PBKDF2 (600,000 iterations)** for password-based key derivation
* Encrypted-only save path
* Incremental encrypted journal writes with compaction on lock/threshold
* Tamper-evident backup integrity (HMAC for numbered backups)
* Tamper-evident event logging for selected backup-integrity events
* Short delays between retries and a three-attempt limit per unlock flow; there is no persistent lockout
* No hardcoded keys or credentials
* App-managed sensitive runtime state is cleared on lock; complete erasure of every plaintext copy from JVM memory cannot be guaranteed
* Encrypted backups and journal sidecar handling
* Strict owner-only permission enforcement for security-critical artifacts
* Clipboard auto-clear to reduce accidental exposure

👉 See [SECURITY.md](SECURITY.md) for detailed technical information.

### Why this matters

Many lightweight note tools optimize for convenience first and security second.

KryptoNotes is designed to keep fast note writing UX while enforcing encrypted storage and adding practical hardening around backup integrity and local file handling.

***

## ⚠️ Security Model

KryptoNotes is designed to protect against:

* Unauthorized access to local files or backups
* Offline attacks on encrypted data
* Opportunistic tampering of local security metadata

It does **not protect against**:

* Malware or keyloggers
* System-level compromise
* Memory access during an active session
* Attackers with full access to your user profile and host metadata
* Clipboard contents after abrupt termination; startup cleanup is best-effort and only runs when the app is launched again

Note: Windows uses current-user DPAPI for local audit metadata keys when available, with an AES-GCM-wrapped fallback. macOS and Linux use an AES-GCM-wrapped key and a random master secret protected by local file permissions. Copying that app-data directory can expose the fallback master secret; neither approach is hardware-backed.

👉 Security depends on:

* using a **trusted system**
* choosing a **strong, unique password**

***

## ✨ Features

* Tabbed interface for writing and browsing logs
* Fast entry workflow with automatic timestamps
* Encrypted storage (AES-GCM)
* Secure password handling with retry delays
* Built-in password generator (random + passphrase)
* Clipboard auto-clear for sensitive content
* Manual lock/unlock
* Incremental encrypted journaling for faster secure saves
* Advanced search (case sensitivity, navigation, filtering)
* Markdown rendering in full log view
* Info panel (entries, days logged, file size)
* Manual and optional automatic backups
* Single-instance enforcement
* Right-click editing (delete, timestamp modification)
* Support for multiple timestamp formats (ISO, US, EU, etc.)
* System tray integration
* GPLv3 licensed

> Note: system tray integration depends on desktop environment support. Some Linux sessions (especially minimal/Wayland setups) may not show a tray icon.

***

## ⚙️ System Requirements

* **Java 17+**
* \~25–50 MB RAM
* \~200 MB free disk space
* **Supported:** Windows, macOS, Linux

***

## 📦 Footprint

* No external application dependencies beyond Java
* Encrypted journal sidecars may accompany the main log while entries are being added

This results in:

* fast startup
* easy portability
* minimal installation complexity

***

## 🔐 Encryption Notes

* Uses **AES-GCM** for authenticated encryption
* Keys derived from your password using PBKDF2
* Password is never written to disk
* Locking clears app-managed sensitive state, but cannot guarantee erasure of every plaintext copy from JVM memory
* Failed-attempt counts apply only to the current unlock flow and are not persisted; this UI limit does not slow offline password guessing
* Security events are persisted in a tamper-evident anchored chain
* Backup copies can be integrity-verified

⚠️ **Important:**  
If you forget your password, encrypted data cannot be recovered.

***

### Password Recommendations

* New encryption passwords must be **20+ characters**. This creation requirement does not prevent unlocking existing files with older passwords.
* Prefer random or passphrase-based passwords
* Avoid reuse and predictable patterns
* Use a password manager where possible

***

## 🛠️ Building from Source

### Windows

```bash
cd src
build.bat
```

### Linux / macOS

```bash
cd src
chmod +x build.sh
./build.sh
```

***

### Manual Build

```bash
cd src
javac -encoding UTF-8 -d . $(find . -name "*.java" ! -path "*/test/*")
jar cvfm ../build/kryptonotes.jar manifest.txt \
LogHog.class main/*.class gui/*.class filehandling/*.class \
clipboard/*.class browser/*.class \
encryption/*.class markdown/*.class services/*.class \
main/*.class security/*.class utils/*.class \
-C .. LICENSE.md -C . resources/
```

***

### Run

```bash
java -jar build/kryptonotes.jar
```

If you built with `build.sh` / `build.bat`, use the timestamped artifact:

```bash
java -jar build/kryptonotes-<timestamp>.jar
```

or use `build/run-latest.sh` (Linux/macOS) / `build/run-latest.bat` (Windows).

***

## 🧪 Testing

KryptoNotes includes tests using **JUnit 5**.

### Running Tests

```bash
bash src/run_tests.sh
```

The script caches `junit-platform-console-standalone-1.10.2.jar` in `.tools/`, compiles the main sources plus `src/test/java/`, and runs the full JUnit 5 suite. If the JUnit download is unavailable and the jar is not already cached, the script exits with a clear error message.

### Notes

* Test classes are in `src/test/java/`
* JUnit 5 is fetched automatically by `src/run_tests.sh`; no separate local installation is required

***

## 📚 Documentation

* [Architecture](ARCHITECTURE.md)
* [Security](SECURITY.md)
* [Help](src/help.md)
* [Changelog](CHANGELOG.md)

***

## 📄 License

Licensed under **GNU GPL v3**.  
See the top-level [`LICENSE.md`](LICENSE.md) for details.

***

## 🔗 Repository

GitHub:  
<http://github.com/johandersson/KryptoNotes>

***
