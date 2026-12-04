# 📘 Welcome to KryptoNotes for encrypted notes

## Purpose

KryptoNotes is designed for **fast, focused note-taking with strong encryption**. Your notes are stored in encrypted log files.

When the application starts, the editor is immediately focused so you can begin writing without interruption. Press **Ctrl+S** (or **Cmd+S** on macOS) or click **Save** to store your entry as a timestamped log entry and automatically clear the editor for the next note.

After a successful unlock, focus returns to the editor automatically when the first (entry) tab is active.

This workflow allows rapid, continuous note-taking with minimal friction.

## ⚡ Lightweight & Cross-Platform

* No external runtime dependencies beyond Java
* Built in **pure Java**, ensuring consistent behavior across platforms
* Runs on **Windows, macOS, and Linux**

The application starts quickly and is designed to be efficient for everyday use.

## 🗂️ .LOG Format Compatibility

KryptoNotes uses a familiar `.LOG`-style entry format, but encrypted-only mode does not open plaintext `.LOG` files.

* Open an existing encrypted KryptoNotes file or restore an encrypted backup
* New files are created **encrypted**
* Search, filtering, and formatting are built into the app

### About the Format

KryptoNotes is inspired by the classic **Notepad `.LOG` behavior**, where timestamps are appended automatically.  
It extends this concept with:

* structured entries
* search and filtering
* always-on encryption
* backups
* markdown rendering

# 🔐 Security Overview

KryptoNotes uses **modern cryptographic techniques and secure coding practices** to protect data at rest.

### Key Security Features

* **AES-256-GCM authenticated encryption**
* **PBKDF2 (600,000 iterations)** for key derivation
* Progressive delay on failed password attempts
* App-managed sensitive data is cleared on lock; Java cannot guarantee erasure of every plaintext copy from process memory
* Clipboard auto-clearing for sensitive content
* Encrypted backups
* Secure file handling and path validation
* Static analysis tools used to detect common vulnerability classes

👉 See [SECURITY.md](../../SECURITY.md) for detailed technical information.

## ⚠️ Security Model (Important)

KryptoNotes is designed to protect:

* Local files and backups against unauthorized access
* Data at rest from offline attacks

It does **not protect against**:

* Malware or keyloggers
* Attackers with access to system memory during an active session
* Clipboard access after unexpected termination

👉 Security ultimately depends on:

* a **trusted system**
* and a **strong password**

## 🪟 Platform note (Windows, macOS, Linux)

On some systems, file privacy rules work differently behind the scenes.  
KryptoNotes still encrypts your notes, but your overall protection also depends on your device setup.

For best protection:

* Use your own user account (not a shared one)
* Keep full-disk encryption enabled (like BitLocker or FileVault)
* Keep your OS and antivirus/security updates current

## 📋 Clipboard Security

Sensitive data copied from KryptoNotes is protected with:

* **Automatic clearing** after a configurable timeout (5–30 seconds, always enabled)
* Manual "Clear Clipboard" option
* User warnings when copying sensitive content

### ⚠️ Limitation

If the app is terminated unexpectedly (e.g., crash, forced quit):

* Clipboard contents remain available while the app is stopped. On its next launch, KryptoNotes attempts to clear content that still matches its recovery marker, but this is best-effort and not immediate or guaranteed.

👉 Manually clear the clipboard after unexpected termination; do not rely on recovery.

# ✨ Key Features

* **Tabbed interface** for writing and browsing logs
* **Quick entry workflow** with automatic timestamps
* **Advanced search and filtering**
* **Single-instance enforcement**
* **Right-click actions** (edit date, delete, copy)
* **Always-on encryption**
* **Always-on auto-lock and clipboard auto-clear**
* **Manual lock / unlock**
* **Backup and restore support**
* **System tray integration**

# ⌨️ Keyboard Shortcuts

* **Ctrl/Cmd+S** – Save entry
* **Ctrl/Cmd+N** – New quick entry
* **Ctrl/Cmd+R** – Refresh log
* **Ctrl/Cmd+F** – Search
* **Ctrl+L** – Lock file from any view or app dialog (same as **Lock File** or auto-lock; closes open dialogs and does not unlock)

# 🔎 Filtering Entries

* **Search bar** for keyword filtering
* **Year and month filters** for time-based queries
* Optional whole-word and case-sensitive text search

# 🧩 System Tray Features

* Quick access to recent entries
* Add new entries directly
* Clipboard control (clear sensitive data)
* Access clipboard security settings

> Note: system tray integration depends on desktop environment support. Some Linux sessions may not expose a tray icon.

# 💾 Backup and Restore

### Backups

* Manual backup from Settings
* Automatic backups (optional)
* Backups preserve encryption state

### Important Notes

* File overwrite uses best-effort secure deletion
* On SSDs, deletion is not guaranteed due to hardware behavior

### Import

In **Settings**, choose **Import from Backup** and select your encrypted `.enc` or `.bak.enc` file. Unique entries from the active log and backup are preserved. If matching timestamps are found, KryptoNotes previews both versions:

* **Overwrite Duplicates** replaces current entries at those timestamps with the backup versions
* **Merge Duplicates** keeps both current and backup entries
* **Cancel** leaves the active log unchanged

Duplicate previews contain decrypted note text and are treated as sensitive windows. Locking the app closes and clears the preview and cancels the import.

### Import an unencrypted .LOG file

In **Settings**, choose **Import unencrypted .LOG-file** to bring a plain-text Notepad-style `.LOG` file (`.txt` or `.log`) into your encrypted log. The file must contain timestamped `.LOG` entries; encrypted files are rejected here and belong under **Import from Backup**.

* Imported entries are always saved into your encrypted log file; the plain text is never stored unencrypted
* Duplicate timestamps use the same preview with **Overwrite Duplicates**, **Merge Duplicates**, or **Cancel**
* After a successful import, KryptoNotes offers to securely wipe the original unencrypted file (this cannot be undone)
* In-memory copies of the unencrypted text are dropped as soon as the import completes

# 🔐 Encryption

### Encryption Policy

* Encryption is always enabled
* Requires a strong password
* Password is never stored on disk

### Security Notes

* Encryption uses **AES-GCM**, a widely used authenticated encryption mode
* Keys are derived using PBKDF2 with a high iteration count
* Sensitive data is cleared from memory after use

### Password Attempts

* New encryption passwords must be at least **20 characters**.
* You can enter a password up to **3 times per unlock session**; this limit is not persisted and does not restrict offline password guessing.
* After 3 failed attempts, the unlock flow ends; during startup, the application exits

⚠️ **Important:**  
If you forget your password, your data **cannot** be recovered.  
Your password is the only thing that cannot be recovered — write it down and store it safely.

### File Self-Containment and Recovery

Your encrypted log data keeps its encryption metadata in the file headers, but active storage may now include a small encrypted journal sidecar during editing. This means:

* If you lose your `.kryptonotes/settings.properties` file, your data is **not** permanently lost
* KryptoNotes will automatically recover the salt from the encrypted file headers when you next open it
* You need your **password** plus the encrypted snapshot and any journal sidecar still present to regain full access
* Reinstalling the app or moving the files to a new machine works seamlessly

The only unrecoverable scenario is losing your password.

### Password Recommendations

* Use a strong, unique password (20+ characters are required for new encryption).
* Prefer random or passphrase-based passwords
* Avoid reuse across services
* Use a password manager

### Password Generator

KryptoNotes includes a built-in generator:

* Random passwords
* Diceware-style passphrases
* Strength indicator

### Password Dialog

* Type your password in the masked field
* Click the **eye button** (or hold **ESC**) to peek at the password while typing — release to re-mask it
* Press **Enter** to confirm, **Cancel** to abort

### Usage

* Password is required on application startup
* Short increasing delays are applied between retries. The three-attempt limit applies only to the current unlock flow; it is not a persistent lockout.

### Lock / Unlock

* Lock clears app-managed sensitive data and disables editing. Java cannot guarantee that every plaintext copy is erased from process memory.
* Unlock requires password re-entry
* Unlock from any view: click the **Unlock** link in the locked entry or log list area, or use the **Unlock File** button in the Full Log tab
* After a successful unlock, focus returns to the editor when the first (entry) tab is active

### Performance Note

Encryption introduces a small delay during loading and saving.  
Decrypted data is read on demand; active UI state and pending edits may still keep plaintext in memory during use. Incremental appends are buffered into a journal sidecar and compacted back into the main snapshot on lock or after the journal grows.

# ✏️ Editing Entries

* **Edit Timestamp** via right-click
* **Delete Entries** with confirmation
* **Copy to clipboard** (with auto-clear protection)

# 🔗 Links

You can include:

* URLs
* Local file links (opening executable/script-like files requires explicit confirmation)
* Other log entries: `[13:23 2022-12-12]` (LogHog format) or `[2022-12-12 13:23]`

Log links also accept every supported international timestamp format:
`[19/12/2022 13:23]`, `[12/19/2022 13:23]`, `[19.12.2022 13:23]`,
and `[19-12-2022 13:23]`. Ambiguous slash dates are interpreted as
day/month/year first, just like the app's timestamp parser. The insertion dialog
stores links in LogHog's `HH:mm yyyy-MM-dd` format, and finds matching entries
even when their timestamp headers use another supported format.

Use **Log link** next to the formatting buttons in either entry editor. Search your
entries by text or date and pick one from the list — no need to type the date yourself.
Selecting an entry fills in its timestamp, and double-clicking inserts the link directly.
You can still type a date and time manually; the dialog checks the format, calendar date,
and whether an entry exists. Errors leave the dialog open so you can correct the input,
or choose **Cancel**.
Click a log link in Preview or Full Log to open the entry in Log Entries, adjusting
the date filter and clearing search if needed. If several entries share the same
timestamp, the last matching entry in the list is selected. Links refer to timestamps
in the current log file; changing or deleting the target timestamp breaks the link.
Log links inside code are displayed as plain text.

Example:

```
http://example.com
file:///path/to/file
```

# 📝 Markdown Support

Supported formatting:

* Headers (`#`)
* Bold / Italic
* Links
* Lists
* Blockquotes
* Inline and block code

Rendering applies in the Full Log view.

# 📄 License

KryptoNotes is licensed under **GPL v3**.  
See the top-level repository `LICENSE.md` for details.

# 📦 Repository

GitHub:  
<http://github.com/johandersson/KryptoNotes>
