package com.krdrx.notesx

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import android.net.Uri
import android.util.AtomicFile
import java.io.FileOutputStream
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import android.content.Intent
import android.media.MediaRecorder
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import android.widget.Toast
import java.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private data class VaultData(
    val columns: MutableList<String>,
    val rows: MutableList<MutableList<String>>,
    val columnWidths: MutableList<Float> = mutableListOf()
) {
    fun json(): String = JSONObject().put("columns", JSONArray(columns)).put("rows", JSONArray().also { a ->
        rows.forEach { row -> a.put(JSONArray(row)) }
    }).put("columnWidths", JSONArray(columnWidths)).toString()

    companion object {
        fun parse(raw: String): VaultData = parse(JSONObject(raw))

        fun parse(o: JSONObject): VaultData {
            val cols = o.getJSONArray("columns")
            val rowsJson = o.getJSONArray("rows")
            val columns = MutableList(cols.length()) { i -> cols.getString(i) }
            val rows = MutableList(rowsJson.length()) { r ->
                val arr = rowsJson.getJSONArray(r)
                MutableList(columns.size) { c -> if (c < arr.length()) arr.optString(c, "") else "" }
            }
            val widthsJson = o.optJSONArray("columnWidths")
            val widths = MutableList(columns.size) { i ->
                (if (widthsJson != null && i < widthsJson.length()) widthsJson.optDouble(i, 132.0).toFloat() else 132f).coerceIn(72f, 520f)
            }
            return VaultData(columns, rows, widths)
        }
        fun empty() = VaultData(mutableListOf("Nama", "Username", "Password", "URL", "Catatan"), mutableListOf(), MutableList(5) { 132f })
    }
}

private data class TaskEntry(val id: String, val title: String, val done: Boolean = false)
private data class AttachmentEntry(val id: String, val name: String, val mime: String, val contentBase64: String)

private data class NoteCard(
    val id: String,
    val title: String,
    val data: VaultData,
    val label: String = "",
    val color: Int = 0,
    val pinned: Boolean = false,
    val updated: Long = System.currentTimeMillis(),
    val tasks: MutableList<TaskEntry> = mutableListOf(),
    val attachments: MutableList<AttachmentEntry> = mutableListOf()
)

private fun noteJson(note: NoteCard): JSONObject {
    val data = JSONObject().put("columns", JSONArray().also { array ->
        note.data.columns.forEach { array.put(it) }
    }).put("rows", JSONArray().also { array ->
        note.data.rows.forEach { row -> array.put(JSONArray().also { cells ->
            row.forEach { cells.put(it) }
        }) }
    }).put("columnWidths", JSONArray(note.data.columnWidths))
    return JSONObject().put("id", note.id).put("title", note.title)
        .put("data", data).put("label", note.label).put("color", note.color)
        .put("pinned", note.pinned).put("updated", note.updated)
        .put("tasks", JSONArray().also { a -> note.tasks.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("done", it.done)) } })
        .put("attachments", JSONArray().also { a -> note.attachments.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("mime", it.mime).put("content", it.contentBase64)) } })
}

private data class VaultStore(
    val notes: MutableList<NoteCard>,
    val darkTheme: Boolean = false,
    val gridMode: Boolean = true,
    val trash: MutableList<NoteCard> = mutableListOf()
) {
    fun json(): String = JSONObject().put("version", 3).put("darkTheme", darkTheme)
        .put("gridMode", gridMode)
        .put("notes", JSONArray().also { a -> notes.forEach { a.put(noteJson(it)) } })
        .put("trashNotes", JSONArray().also { a -> trash.forEach { a.put(noteJson(it)) } })
        .toString()

    companion object {
        fun parse(raw: String): VaultStore {
            val root = JSONObject(raw)
            if (root.has("notes")) {
                fun parseArray(key: String): MutableList<NoteCard> {
                    val array = root.optJSONArray(key) ?: JSONArray()
                    return MutableList(array.length()) { i ->
                        val item = array.getJSONObject(i)
                        NoteCard(
                            item.optString("id", java.util.UUID.randomUUID().toString()),
                            item.optString("title", "Tanpa judul"),
                            VaultData.parse(item.getJSONObject("data")),
                            item.optString("label", ""), item.optInt("color", 0),
                            item.optBoolean("pinned", false), item.optLong("updated", System.currentTimeMillis()),
                            (item.optJSONArray("tasks") ?: JSONArray()).let { a -> MutableList(a.length()) { j -> a.getJSONObject(j).let { TaskEntry(it.optString("id", java.util.UUID.randomUUID().toString()), it.optString("title", ""), it.optBoolean("done", false)) } } },
                            (item.optJSONArray("attachments") ?: JSONArray()).let { a -> MutableList(a.length()) { j -> a.getJSONObject(j).let { AttachmentEntry(it.optString("id", java.util.UUID.randomUUID().toString()), it.optString("name", "lampiran"), it.optString("mime", "application/octet-stream"), it.optString("content", "")) } } }
                        )
                    }
                }
                return VaultStore(parseArray("notes"), root.optBoolean("darkTheme", false),
                    root.optBoolean("gridMode", true), parseArray("trashNotes"))
            }
            // Migrasi otomatis format lama: satu spreadsheet menjadi kartu pertama.
            val legacy = VaultData.parse(raw)
            return VaultStore(mutableListOf(NoteCard(
                java.util.UUID.randomUUID().toString(), "Catatan Utama", legacy
            )))
        }
        fun empty() = VaultStore(mutableListOf())
    }
}

private class VaultCrypto(private val context: Context) {
    private val file = File(context.filesDir, "vault.enc")
    private val atomicFile = AtomicFile(file)
    @Volatile private var cachedPin: String? = null
    @Volatile private var cachedKey: SecretKeySpec? = null
    @Volatile private var cachedSalt: ByteArray? = null
    fun exists() = file.exists() || File(file.path + ".bak").exists() || File(file.path + ".new").exists()
    fun exportBytes(): ByteArray = atomicFile.readFully()

    @Synchronized fun restoreBackup(bytes: ByteArray, pin: String): VaultStore {
        require(bytes.size > 29 && bytes[0].toInt() == 1) { "Format cadangan tidak valid." }
        val salt = bytes.copyOfRange(1, 17)
        val iv = bytes.copyOfRange(17, 29)
        val encrypted = bytes.copyOfRange(29, bytes.size)
        val secretKey = key(pin, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val restored = VaultStore.parse(String(cipher.doFinal(encrypted), Charsets.UTF_8))
        val output = atomicFile.startWrite()
        try {
            output.write(bytes)
            atomicFile.finishWrite(output)
        } catch (e: Exception) {
            atomicFile.failWrite(output)
            throw e
        }
        cachedPin = pin
        cachedSalt = salt
        cachedKey = secretKey
        return restored
    }

    private fun key(pin: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 600_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    @Synchronized private fun keyForSave(pin: String): Pair<ByteArray, SecretKeySpec> {
        val currentSalt = cachedSalt
        val currentKey = cachedKey
        if (cachedPin == pin && currentSalt != null && currentKey != null) return currentSalt to currentKey
        val salt = if (file.exists() && file.length() > 17) file.readBytes().copyOfRange(1, 17)
            else ByteArray(16).also(SecureRandom()::nextBytes)
        val derived = key(pin, salt)
        cachedPin = pin
        cachedSalt = salt
        cachedKey = derived
        return salt to derived
    }

    @Synchronized fun clearKey() {
        cachedPin = null
        cachedKey = null
        cachedSalt = null
    }

    fun save(pin: String, data: VaultStore) {
        val (salt, secretKey) = keyForSave(pin)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(data.json().toByteArray(Charsets.UTF_8))
        val output = atomicFile.startWrite()
        try {
            output.write(byteArrayOf(1) + salt + iv + encrypted)
            atomicFile.finishWrite(output)
        } catch (e: Exception) {
            atomicFile.failWrite(output)
            throw e
        }
    }

    fun load(pin: String): VaultStore {
        val bytes = file.readBytes()
        require(bytes.size > 29 && bytes[0].toInt() == 1) { "Format vault tidak valid." }
        val salt = bytes.copyOfRange(1, 17)
        val iv = bytes.copyOfRange(17, 29)
        val encrypted = bytes.copyOfRange(29, bytes.size)
        val secretKey = key(pin, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val loaded = VaultStore.parse(String(cipher.doFinal(encrypted), Charsets.UTF_8))
        cachedPin = pin
        cachedSalt = salt
        cachedKey = secretKey
        return loaded
    }
}

private fun highlightMatches(text: String, query: String) = buildAnnotatedString {
    append(text)
    if (query.isBlank() || text.isEmpty()) return@buildAnnotatedString
    val source = text.lowercase()
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return@buildAnnotatedString
    var start = 0
    while (start <= source.length - needle.length) {
        val index = source.indexOf(needle, start)
        if (index < 0) break
        addStyle(
            SpanStyle(
                background = Color(0xFFFFD54F),
                color = Color(0xFF202020),
                fontWeight = FontWeight.Bold
            ),
            index,
            index + needle.length
        )
        start = index + needle.length
    }
}

private val Tosca = Color(0xFF009688)
private val LightBg = Color(0xFFF4FAF8)
private val DarkBg = Color(0xFF102A27)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContent { NotesXApp() }
    }
}

@Composable
private fun NotesXApp() {
    val context = LocalContext.current
    val crypto = remember { VaultCrypto(context) }
    var dark by remember { mutableStateOf(false) }
    var unlocked by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf(VaultStore.empty()) }
    var pin by remember { mutableStateOf("") }
    var pinConfirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var isSetup by remember { mutableStateOf(!crypto.exists()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val saveMutex = remember { Mutex() }
    var selectedBackup by remember { mutableStateOf<Uri?>(null) }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            try {
                val bytes = saveMutex.withLock { withContext(Dispatchers.IO) { crypto.exportBytes() } }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                        ?: error("Lokasi cadangan tidak dapat dibuka.")
                }
                error = "Cadangan terenkripsi berhasil disimpan."
            } catch (e: Exception) {
                error = "Ekspor gagal: ${e.message ?: "galat penyimpanan"}"
            }
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selectedBackup = uri
        if (uri != null) error = "Berkas dipilih. Masukkan kata sandi vault lama, lalu tekan Pulihkan."
    }

    val bg = if (dark) DarkBg else LightBg
    val surface = if (dark) Color(0xFF193B36) else Color.White
    val text = if (dark) Color(0xFFE7F4F1) else Color(0xFF173B35)
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFF54D6C5), background = bg, surface = surface,
        onSurface = text, onBackground = text,
        primaryContainer = Color(0xFF24534C), onPrimaryContainer = Color(0xFFE7F4F1),
        outlineVariant = Color(0xFF52716C)
    ) else lightColorScheme(
        primary = Tosca, background = bg, surface = surface,
        onSurface = text, onBackground = text,
        primaryContainer = Color(0xFFD7F0EB), onPrimaryContainer = Color(0xFF173B35),
        outlineVariant = Color(0xFFB7C9C4)
    )

    MaterialTheme(colorScheme = scheme) {
        if (!unlocked) {
            LockScreen(
                setup = isSetup, pin = pin, onPin = { pin = it },
                confirm = pinConfirm, onConfirm = { pinConfirm = it },
                error = error, dark = dark, busy = busy,
                onChooseBackup = { importBackup.launch(arrayOf("*/*")) },
                onRestoreBackup = {
                    val uri = selectedBackup
                    if (uri == null) error = "Pilih berkas cadangan terlebih dahulu."
                    else if (pin.isBlank()) error = "Masukkan kata sandi vault lama."
                    else {
                        busy = true
                        scope.launch {
                            try {
                                val restored = withContext(Dispatchers.IO) {
                                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                        ?: throw IllegalStateException("Berkas tidak dapat dibaca.")
                                    crypto.restoreBackup(bytes, pin)
                                }
                                data = restored
                                dark = restored.darkTheme
                                isSetup = false
                                selectedBackup = null
                                pinConfirm = ""
                                error = ""
                                unlocked = true
                            } catch (_: Exception) {
                                error = "Pemulihan gagal. Kata sandi salah atau berkas cadangan rusak."
                            } finally { busy = false }
                        }
                    }
                }
            ) {
                if (!busy) {
                    if (isSetup && (pin.length < 10 || pin != pinConfirm)) {
                        error = "Kata sandi minimal 10 karakter dan konfirmasi harus sama."
                    } else if (pin.isBlank()) {
                        error = "Masukkan kata sandi terlebih dahulu."
                    } else {
                        busy = true
                        error = ""
                        val password = pin
                        scope.launch {
                            try {
                                val loaded = withContext(Dispatchers.IO) {
                                    if (isSetup) {
                                        check(!crypto.exists()) { "Vault sudah ada. Setup dibatalkan untuk melindungi data." }
                                        val fresh = VaultStore.empty()
                                        crypto.save(password, fresh)
                                        fresh
                                    } else {
                                        crypto.load(password)
                                    }
                                }
                                data = loaded
                                dark = loaded.darkTheme
                                isSetup = false
                                pinConfirm = ""
                                unlocked = true
                            } catch (_: Exception) {
                                error = if (isSetup) "Gagal membuat vault. Coba lagi." else "Kata sandi salah atau data vault rusak."
                                if (!isSetup) pin = ""
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
            }
        } else {
            DisposableEffect(Unit) {
                windowSecure(context, true)
                onDispose { windowSecure(context, false) }
            }
            VaultHomeScreen(
                store = data.copy(darkTheme = dark),
                onStoreChange = { updated ->
                    data = updated
                    dark = updated.darkTheme
                    val password = pin
                    scope.launch {
                        saveMutex.withLock {
                            // Salin data besar di dispatcher latar, bukan thread UI.
                            val snapshot = withContext(Dispatchers.Default) {
                                updated.copy(
                                    notes = updated.notes.map { note ->
                                        note.copy(data = VaultData(
                                            note.data.columns.toMutableList(),
                                            note.data.rows.map { it.toMutableList() }.toMutableList(),
                                            note.data.columnWidths.toMutableList()
                                        ), tasks = note.tasks.toMutableList(), attachments = note.attachments.toMutableList())
                                    }.toMutableList(),
                                    trash = updated.trash.map { note ->
                                        note.copy(data = VaultData(
                                            note.data.columns.toMutableList(),
                                            note.data.rows.map { it.toMutableList() }.toMutableList(),
                                            note.data.columnWidths.toMutableList()
                                        ), tasks = note.tasks.toMutableList(), attachments = note.attachments.toMutableList())
                                    }.toMutableList()
                                )
                            }
                            withContext(Dispatchers.IO) { crypto.save(password, snapshot) }
                        }
                    }
                },
                onLock = {
                    unlocked = false
                    pin = ""
                    pinConfirm = ""
                    data = VaultStore.empty()
                    crypto.clearKey()
                },
                onExportBackup = { exportBackup.launch("Notes-X-krdrx-backup.vault") }
            )
        }
    }
}

private fun windowSecure(context: Context, enabled: Boolean) {
    val activity = context as? ComponentActivity ?: return
    if (enabled) activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

@Composable
private fun LockScreen(
    setup: Boolean, pin: String, onPin: (String) -> Unit,
    confirm: String, onConfirm: (String) -> Unit, error: String, dark: Boolean,
    busy: Boolean, onChooseBackup: () -> Unit, onRestoreBackup: () -> Unit, submit: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(if (dark) DarkBg else LightBg).padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.Lock, null, tint = Tosca, modifier = Modifier.size(54.dp))
        Spacer(Modifier.height(16.dp))
        Text("Notes-X-krdrx", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(if (setup) "Buat kata sandi utama (minimal 10 karakter)" else "Masukkan kata sandi untuk membuka vault")
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(pin, onPin, label = { Text("Kata sandi utama") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        if (setup) {
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(confirm, onConfirm, label = { Text("Ulangi kata sandi") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), )
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
        if (busy) {
            Spacer(Modifier.height(12.dp))
            CircularProgressIndicator()
            Text("Memproses enkripsi, tunggu sebentar...")
        }
        Spacer(Modifier.height(18.dp))
        Button(onClick = submit, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Memproses..." else if (setup) "Buat Vault" else "Buka")
        }
        if (setup) {
            TextButton(onClick = onChooseBackup, enabled = !busy) { Text("Pilih cadangan untuk dipulihkan") }
            if (error.startsWith("Berkas dipilih")) {
                TextButton(onClick = onRestoreBackup, enabled = !busy) { Text("Pulihkan cadangan") }
            }
        }
    }
}

@Composable
private fun VaultHomeScreen(
    store: VaultStore,
    onStoreChange: (VaultStore) -> Unit,
    onLock: () -> Unit,
    onExportBackup: () -> Unit
) {
    var activeId by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var grid by remember(store.gridMode) { mutableStateOf(store.gridMode) }
    var showMeta by remember { mutableStateOf<NoteCard?>(null) }
    var actionNote by remember { mutableStateOf<NoteCard?>(null) }
    var colorNote by remember { mutableStateOf<NoteCard?>(null) }
    var deleteNote by remember { mutableStateOf<NoteCard?>(null) }
    var showTrash by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }

    BackHandler {
        when {
            showMeta != null -> showMeta = null
            actionNote != null -> actionNote = null
            colorNote != null -> colorNote = null
            deleteNote != null -> deleteNote = null
            showTrash -> showTrash = false
            creating -> creating = false
            activeId != null -> activeId = null
            else -> onLock()
        }
    }

    val active = store.notes.firstOrNull { it.id == activeId }
    if (active != null) {
        SpreadsheetScreen(
            note = active,
            initialQuery = search,
            onBack = { activeId = null },
            onChange = { changed ->
                onStoreChange(store.copy(notes = store.notes.map { if (it.id == changed.id) changed else it }.toMutableList()))
            }
        )
        return
    }

    if (showTrash) {
        TrashScreen(
            notes = store.trash,
            onBack = { showTrash = false },
            onRestore = { note ->
                onStoreChange(store.copy(notes = (store.notes + note).toMutableList(),
                    trash = store.trash.filterNot { it.id == note.id }.toMutableList()))
            },
            onDeletePermanently = { note ->
                onStoreChange(store.copy(trash = store.trash.filterNot { it.id == note.id }.toMutableList()))
            },
            onEmptyTrash = { onStoreChange(store.copy(trash = mutableListOf())) }
        )
        return
    }

    if (creating) {
        NewNoteScreen(
            onCancel = { creating = false },
            onCreate = { title, label, color ->
                val note = NoteCard(java.util.UUID.randomUUID().toString(), title, VaultData.empty(), label, color)
                onStoreChange(store.copy(notes = (store.notes + note).toMutableList()))
                creating = false
                activeId = note.id
            }
        )
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Notes-X-krdrx", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                Text("${store.notes.size} catatan", style = MaterialTheme.typography.labelSmall)
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp).clickable {
                    onStoreChange(store.copy(darkTheme = !store.darkTheme))
                }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (store.darkTheme) Icons.Default.WbSunny else Icons.Default.DarkMode,
                        contentDescription = "Ganti tema",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(23.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp).clickable {
                    grid = !grid
                    onStoreChange(store.copy(gridMode = grid))
                }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (grid) Icons.Default.ViewAgenda else Icons.Default.GridView,
                        contentDescription = "Ganti tampilan",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(23.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp).clickable(onClick = onLock)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = "Kunci",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }
        OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Cari judul, label, atau isi...") }, singleLine = true)
        Spacer(Modifier.height(10.dp))
        val sorted = store.notes.sortedWith(compareByDescending<NoteCard> { it.pinned }.thenByDescending { it.updated })
            .filter { search.isBlank() || it.title.contains(search, true) || it.label.contains(search, true) ||
                it.data.rows.any { row -> row.any { cell -> cell.contains(search, true) } } }
        if (grid) {
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
                modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(sorted.size) { index ->
                    NoteCardView(sorted[index], query = search, onOpen = { activeId = sorted[index].id },
                        onPin = { note -> onStoreChange(store.copy(notes = store.notes.map { if (it.id == note.id) it.copy(pinned = !it.pinned) else it }.toMutableList())) },
                        onMore = { showMeta = sorted[index] }, onLongPress = { actionNote = sorted[index] })
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                itemsIndexed(sorted) { _, note ->
                    NoteCardView(note, query = search, onOpen = { activeId = note.id },
                        onPin = { item -> onStoreChange(store.copy(notes = store.notes.map { if (it.id == item.id) it.copy(pinned = !it.pinned) else it }.toMutableList())) },
                        onMore = { showMeta = note }, onLongPress = { actionNote = note }, fullWidth = true)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { showTrash = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Tempat Sampah (${store.trash.size})")
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = onExportBackup, modifier = Modifier.fillMaxWidth()) {
            Text("Ekspor cadangan terenkripsi")
        }
        Spacer(Modifier.height(8.dp))
        ExtendedFloatingActionButton(
            onClick = { creating = true },
            modifier = Modifier.align(Alignment.End),
            icon = { Icon(Icons.Default.NoteAdd, null) },
            text = { Text("Buat Catatan") }
        )
    }

    if (showMeta != null) {
        val note = showMeta!!
        var title by remember(note.id) { mutableStateOf(note.title) }
        var label by remember(note.id) { mutableStateOf(note.label) }
        var color by remember(note.id) { mutableIntStateOf(note.color) }
        AlertDialog(
            onDismissRequest = { showMeta = null },
            title = { Text("Detail catatan") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Judul") }, singleLine = true)
                    OutlinedTextField(label, { label = it }, label = { Text("Label") }, singleLine = true)
                    Text("Warna kartu")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 1, 2, 3, 4, 5, 6, 7).forEach { value ->
                            val colors = listOf(Color(0xFF80CBC4), Color(0xFF90CAF9), Color(0xFFA5D6A7), Color(0xFFFFCC80), Color(0xFFCE93D8), Color(0xFFEF9A9A), Color(0xFFB0BEC5), Color(0xFF80DEEA))
                            Surface(
                                modifier = Modifier.size(30.dp).clickable { color = value },
                                color = colors[value], shape = RoundedCornerShape(50),
                                border = if (color == value) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null
                            ) {}
                        }
                    }
                    TextButton(onClick = {
                        deleteNote = note
                        showMeta = null
                    }) { Text("Pindahkan ke Tempat Sampah", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onStoreChange(store.copy(notes = store.notes.map {
                        if (it.id == note.id) it.copy(title = title.ifBlank { "Tanpa judul" }, label = label, color = color, updated = System.currentTimeMillis()) else it
                    }.toMutableList()))
                    showMeta = null
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { showMeta = null }) { Text("Batal") } }
        )
    }

    if (actionNote != null) {
        val note = actionNote!!
        AlertDialog(onDismissRequest = { actionNote = null }, title = { Text(note.title) },
            text = { Text("Pilih tindakan untuk catatan ini.") },
            confirmButton = { TextButton(onClick = { colorNote = note; actionNote = null }) { Text("Ubah warna kartu") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { deleteNote = note; actionNote = null }) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { actionNote = null }) { Text("Batal") }
                }
            })
    }

    if (colorNote != null) {
        val note = colorNote!!
        val palette = listOf(0xFF80CBC4, 0xFF90CAF9, 0xFFA5D6A7, 0xFFFFCC80, 0xFFCE93D8, 0xFFEF9A9A, 0xFFB0BEC5, 0xFF80DEEA).map { Color(it) }
        AlertDialog(onDismissRequest = { colorNote = null }, title = { Text("Ubah warna kartu") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    palette.chunked(4).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { shade ->
                                val index = palette.indexOf(shade)
                                Surface(Modifier.size(34.dp).clickable {
                                    onStoreChange(store.copy(notes = store.notes.map { if (it.id == note.id) it.copy(color = index) else it }.toMutableList()))
                                    colorNote = null
                                }, color = shade, shape = RoundedCornerShape(50)) {}
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { colorNote = null }) { Text("Batal") } })
    }

    if (deleteNote != null) {
        val note = deleteNote!!
        AlertDialog(onDismissRequest = { deleteNote = null }, title = { Text("Pindahkan ke Tempat Sampah?") },
            text = { Text("“${note.title}” dapat dipulihkan kapan saja dari Tempat Sampah.") },
            confirmButton = { TextButton(onClick = {
                onStoreChange(store.copy(notes = store.notes.filterNot { it.id == note.id }.toMutableList(),
                    trash = (store.trash.filterNot { it.id == note.id } + note).toMutableList()))
                deleteNote = null
            }) { Text("Pindahkan") } },
            dismissButton = { TextButton(onClick = { deleteNote = null }) { Text("Batal") } })
    }


}

@Composable
private fun TrashScreen(
    notes: List<NoteCard>,
    onBack: () -> Unit,
    onRestore: (NoteCard) -> Unit,
    onDeletePermanently: (NoteCard) -> Unit,
    onEmptyTrash: () -> Unit
) {
    var pendingDelete by remember { mutableStateOf<NoteCard?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Kembali") }
            Text("Tempat Sampah", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        if (notes.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Tempat Sampah kosong") }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { confirmEmpty = true }) { Text("Kosongkan Tempat Sampah", color = MaterialTheme.colorScheme.error) }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(notes) { _, note ->
                    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(note.title, fontWeight = FontWeight.Bold)
                            if (note.label.isNotBlank()) Text(note.label, style = MaterialTheme.typography.labelSmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { onRestore(note) }) { Text("Pulihkan") }
                                TextButton(onClick = { pendingDelete = note }) { Text("Hapus permanen", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (pendingDelete != null) {
        val note = pendingDelete!!
        AlertDialog(onDismissRequest = { pendingDelete = null },
            title = { Text("Hapus permanen?") },
            text = { Text("Catatan “${note.title}” tidak dapat dipulihkan.") },
            confirmButton = { TextButton(onClick = { onDeletePermanently(note); pendingDelete = null }) {
                Text("Hapus permanen", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Batal") } })
    }
    if (confirmEmpty) {
        AlertDialog(onDismissRequest = { confirmEmpty = false },
            title = { Text("Kosongkan Tempat Sampah?") },
            text = { Text("Semua ${notes.size} catatan akan dihapus permanen.") },
            confirmButton = { TextButton(onClick = { onEmptyTrash(); confirmEmpty = false }) {
                Text("Kosongkan", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Batal") } })
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NoteCardView(
    note: NoteCard,
    query: String,
    onOpen: () -> Unit,
    onPin: (NoteCard) -> Unit,
    onMore: () -> Unit,
    onLongPress: () -> Unit,
    fullWidth: Boolean = false
) {
    val palette = listOf(Color(0xFFE0F2F1), Color(0xFFE3F2FD), Color(0xFFE8F5E9), Color(0xFFFFF3E0), Color(0xFFF3E5F5), Color(0xFFFFEBEE), Color(0xFFECEFF1), Color(0xFFE0F7FA))
    val darkPalette = listOf(Color(0xFF214A45), Color(0xFF243F59), Color(0xFF294A35), Color(0xFF55412A), Color(0xFF4A3454), Color(0xFF56343A), Color(0xFF3B454A), Color(0xFF24464A))
    val background = if (MaterialTheme.colorScheme.background == DarkBg) darkPalette[note.color.coerceIn(0,7)] else palette[note.color.coerceIn(0,7)]
    Surface(
        color = background, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onLongPress)
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(highlightMatches(note.title, query), Modifier.weight(1f), fontWeight = FontWeight.Bold,
                    maxLines = 2, color = MaterialTheme.colorScheme.onBackground)
                IconButton(onClick = { onPin(note) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.PushPin, "Sematkan",
                        tint = if (note.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = onMore, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Settings, "Detail")
                }
            }
            if (note.label.isNotBlank()) Text(highlightMatches(note.label, query), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
            note.data.rows.take(3).forEach { row ->
                val preview = row.mapIndexedNotNull { index, value ->
                    val name = note.data.columns.getOrNull(index).orEmpty()
                    if (name.contains("password", true) || name.contains("sandi", true) ||
                        name.equals("pin", true) || name.contains("kode", true)) null
                    else value.takeIf { it.isNotBlank() }
                }
                Text(highlightMatches(preview.joinToString("  •  ").take(90), query),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
        }
    }
}

@Composable
private fun NewNoteScreen(
    onCancel: () -> Unit,
    onCreate: (String, String, Int) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var color by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) { Icon(Icons.Default.ArrowBack, "Kembali") }
            Text("Catatan baru", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Judul catatan") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(label, { label = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Label (opsional)") }, singleLine = true)
        Spacer(Modifier.height(12.dp))
        Text("Warna kartu")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(Color(0xFF80CBC4), Color(0xFF90CAF9), Color(0xFFA5D6A7), Color(0xFFFFCC80), Color(0xFFCE93D8), Color(0xFFEF9A9A), Color(0xFFB0BEC5), Color(0xFF80DEEA)).forEachIndexed { index, shade ->
                Surface(modifier = Modifier.size(34.dp).clickable { color = index },
                    color = shade, shape = RoundedCornerShape(50),
                    border = if (color == index) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null) {}
            }
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = { onCreate(title.trim().ifBlank { "Tanpa judul" }, label.trim(), color) },
            modifier = Modifier.fillMaxWidth()) { Text("Buat dan buka spreadsheet") }
    }
}

@Composable
private fun SpreadsheetScreen(
    note: NoteCard,
    initialQuery: String,
    onBack: () -> Unit,
    onChange: (NoteCard) -> Unit
) {
    var query by remember(note.id, initialQuery) { mutableStateOf(initialQuery) }
    var edit by remember { mutableStateOf<Triple<Int, Int, String>?>(null) }
    var columnDialog by remember { mutableStateOf(false) }
    var newColumn by remember { mutableStateOf("") }
    var renameColumn by remember { mutableStateOf<Int?>(null) }
    var renamedTitle by remember { mutableStateOf("") }
    var newTask by remember { mutableStateOf("") }
    var showTaskDialog by remember { mutableStateOf(false) }
    var pendingAttachment by remember { mutableStateOf<AttachmentEntry?>(null) }
    var previewAttachment by remember { mutableStateOf<AttachmentEntry?>(null) }
    val data = note.data
    val context = LocalContext.current
    val latestNote by rememberUpdatedState(note)
    val tableScrollState = rememberScrollState()
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    fun startAudioRecording() {
        try {
            val file = File(context.cacheDir, "notesx-audio-" + System.currentTimeMillis() + ".m4a")
            val activeRecorder = MediaRecorder()
            activeRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            activeRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            activeRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            activeRecorder.setOutputFile(file.absolutePath)
            activeRecorder.prepare()
            activeRecorder.start()
            recorder = activeRecorder
            recordingFile = file
            isRecording = true
        } catch (e: Exception) {
            recorder?.release()
            recorder = null
            recordingFile?.delete()
            recordingFile = null
            Toast.makeText(context, "Perekaman gagal: " + (e.message ?: "galat"), Toast.LENGTH_LONG).show()
        }
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startAudioRecording()
        else Toast.makeText(context, "Izin mikrofon diperlukan untuk merekam audio.", Toast.LENGTH_LONG).show()
    }
    fun stopAudioRecording() {
        val activeRecorder = recorder
        val file = recordingFile
        try {
            activeRecorder?.stop()
            activeRecorder?.release()
            recorder = null
            isRecording = false
            if (file != null && file.exists() && file.length() in 1..(20L * 1024 * 1024)) {
                val encoded = Base64.getEncoder().encodeToString(file.readBytes())
                val recordingName = "Rekaman-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".m4a"
                val item = AttachmentEntry(java.util.UUID.randomUUID().toString(), recordingName, "audio/mp4", encoded)
                onChange(note.copy(attachments = (note.attachments + item).toMutableList(), updated = System.currentTimeMillis()))
                Toast.makeText(context, "Rekaman tersimpan di vault.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Rekaman kosong atau melebihi batas 20 MB.", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            activeRecorder?.release()
            Toast.makeText(context, "Rekaman gagal disimpan.", Toast.LENGTH_LONG).show()
        } finally {
            file?.delete()
            recordingFile = null
            recorder = null
            isRecording = false
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            try { recorder?.stop() } catch (_: Exception) {}
            recorder?.release()
            recordingFile?.delete()
        }
    }
    val pickAttachment = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) { val count = input.read(buffer); if (count < 0) break; total += count; require(total <= 20 * 1024 * 1024) { "Ukuran lampiran maksimal 20 MB." }; output.write(buffer, 0, count) }
                output.toByteArray()
            } ?: throw IllegalStateException("Berkas tidak dapat dibaca.")
            val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
            }
            val name = displayName?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
                ?: "lampiran"
            val extension = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            val inferredMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            val mime = context.contentResolver.getType(uri) ?: inferredMime ?: "application/octet-stream"
            val item = AttachmentEntry(java.util.UUID.randomUUID().toString(), name, mime, Base64.getEncoder().encodeToString(bytes))
            onChange(note.copy(attachments = (note.attachments + item).toMutableList(), updated = System.currentTimeMillis()))
        } catch (e: Exception) { Toast.makeText(context, "Lampiran gagal: " + (e.message ?: "galat"), Toast.LENGTH_LONG).show() }
    }
    val saveAttachment = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = pendingAttachment
        if (uri != null && item != null) try {
            val bytes = Base64.getDecoder().decode(item.contentBase64)
            context.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) } ?: throw IllegalStateException("Lokasi penyimpanan tidak dapat dibuka.")
            Toast.makeText(context, "Lampiran berhasil diekspor.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) { Toast.makeText(context, "Ekspor gagal: " + (e.message ?: "galat"), Toast.LENGTH_LONG).show() }
        pendingAttachment = null
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Kembali") }
            Column(Modifier.weight(1f)) {
                Text(highlightMatches(note.title, query), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (note.label.isNotBlank()) Text(highlightMatches(note.label, query), style = MaterialTheme.typography.labelSmall)
            }
            IconButton(onClick = { columnDialog = true }) { Icon(Icons.Default.Add, "Tambah kolom") }
        }
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Cari data...") }, singleLine = true)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { columnDialog = true }) { Text("+ Kolom") }
            OutlinedButton(onClick = {
                val rows = data.rows.map { it.toMutableList() }.toMutableList()
                rows.add(MutableList(data.columns.size) { "" })
                onChange(note.copy(data = data.copy(rows = rows), updated = System.currentTimeMillis()))
            }) { Text("+ Baris") }
            OutlinedButton(onClick = { showTaskDialog = true }) { Text("Task List") }
            FilledTonalButton(onClick = { pickAttachment.launch(arrayOf("*/*")) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Lampiran")
            }
            if (isRecording) Button(onClick = { stopAudioRecording() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Stop rekam") }
            else OutlinedButton(onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startAudioRecording()
                else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text("Rekam audio") }
        }
        if (note.tasks.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Column(Modifier.padding(8.dp)) {
                    Text("Daftar tugas (" + note.tasks.count { it.done } + "/" + note.tasks.size + ")", fontWeight = FontWeight.Bold)
                    note.tasks.forEach { task ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = task.done, onCheckedChange = { checked ->
                                onChange(note.copy(tasks = note.tasks.map { if (it.id == task.id) it.copy(done = checked) else it }.toMutableList(), updated = System.currentTimeMillis()))
                            })
                            Text(task.title, Modifier.weight(1f))
                            IconButton(onClick = { onChange(note.copy(tasks = note.tasks.filterNot { it.id == task.id }.toMutableList(), updated = System.currentTimeMillis())) }) {
                                Icon(Icons.Default.Delete, "Hapus tugas")
                            }
                        }
                    }
                }
            }
        }
        if (note.attachments.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Column(Modifier.padding(8.dp)) {
                    Text("Lampiran (" + note.attachments.size + ")", fontWeight = FontWeight.Bold)
                    note.attachments.forEach { item ->
                        val isImage = item.mime.startsWith("image/")
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (isImage) previewAttachment = item
                                    else try {
                                        val safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "attachment" }
                                        val file = File(context.cacheDir, "opened-" + item.id + "-" + safeName)
                                        file.writeBytes(Base64.getDecoder().decode(item.contentBase64))
                                        val contentUri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                                        val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(contentUri, item.mime.ifBlank { "*/*" })
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(openIntent)
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Tidak ada aplikasi untuk membuka berkas ini: " + (e.message ?: item.name), Toast.LENGTH_LONG).show()
                                    }
                                }
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isImage) {
                                val thumb = remember(item.id) {
                                    try {
                                        val bytes = Base64.getDecoder().decode(item.contentBase64)
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    } catch (_: Exception) { null }
                                }
                                if (thumb != null) {
                                    Image(bitmap = thumb.asImageBitmap(), contentDescription = item.name,
                                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)),
                                        contentScale = ContentScale.Crop)
                                } else {
                                    Surface(Modifier.size(64.dp), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
                                        Icon(Icons.Default.AttachFile, contentDescription = "Gambar tidak dapat ditampilkan", modifier = Modifier.padding(18.dp))
                                    }
                                }
                            } else {
                                Surface(Modifier.size(44.dp), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
                                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.padding(10.dp))
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, maxLines = 1, fontWeight = FontWeight.Medium)
                                Text(if (isImage) "Ketuk untuk melihat foto" else item.mime,
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            TextButton(onClick = { pendingAttachment = item; saveAttachment.launch(item.name) }) { Text("Ekspor") }
                            IconButton(onClick = { onChange(note.copy(attachments = note.attachments.filterNot { it.id == item.id }.toMutableList(), updated = System.currentTimeMillis())) }) {
                                Icon(Icons.Default.Delete, "Hapus lampiran")
                            }
                        }
                    }
                }
            }
        }
        val screenWidth = LocalConfiguration.current.screenWidthDp.dp - 20.dp
        val width = if (data.columns.size in 1..3) (screenWidth - 16.dp * data.columns.size) / data.columns.size else 132.dp
        val line = MaterialTheme.colorScheme.outlineVariant
        val density = LocalDensity.current.density
        val columnWidths = data.columns.indices.map { col ->
            (data.columnWidths.getOrNull(col)?.takeIf { it != 132f || data.columns.size > 3 } ?: width.value).coerceIn(72f, 520f)
        }
        Row(Modifier.weight(1f).fillMaxWidth().horizontalScroll(tableScrollState)) {
            Column {
                Row {
                    data.columns.forEachIndexed { col, title ->
                        val colWidth = columnWidths[col].dp
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, border = BorderStroke(0.7.dp, line),
                            modifier = Modifier.width(colWidth).height(40.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { renameColumn = col; renamedTitle = title }, modifier = Modifier.weight(1f)) {
                                    Text(highlightMatches(title, query), maxLines = 1, fontWeight = FontWeight.Bold)
                                }
                                IconButton(onClick = {
                                    onChange(note.copy(data = data.copy(
                                        columns = data.columns.toMutableList().also { it.removeAt(col) },
                                        rows = data.rows.map { it.toMutableList().also { r -> if (col < r.size) r.removeAt(col) } }.toMutableList(),
                                        columnWidths = data.columnWidths.toMutableList().also { if (col < it.size) it.removeAt(col) }
                                    ), updated = System.currentTimeMillis()))
                                }, modifier = Modifier.size(26.dp)) { Icon(Icons.Default.Delete, null, modifier = Modifier.size(14.dp)) }
                            }
                        }
                        Box(Modifier.width(16.dp).height(40.dp).background(MaterialTheme.colorScheme.surfaceVariant)
                            .pointerInput(note.id, col) {
                                detectDragGesturesAfterLongPress(onDrag = { change, drag ->
                                    change.consume()
                                    val latest = latestNote
                                    val latestData = latest.data
                                    if (col !in latestData.columns.indices) return@detectDragGesturesAfterLongPress
                                    val widths = MutableList(latestData.columns.size) { i ->
                                        (latestData.columnWidths.getOrNull(i)?.takeIf { it != 132f || latestData.columns.size > 3 } ?: width.value).coerceIn(72f, 520f)
                                    }
                                    widths[col] = (widths[col] + drag.x / density).coerceIn(72f, 520f)
                                    onChange(latest.copy(data = latestData.copy(columnWidths = widths.toMutableList()), updated = System.currentTimeMillis()))
                                })
                            }, contentAlignment = Alignment.Center) {
                            Box(Modifier.width(3.dp).fillMaxHeight(0.72f).background(Color(0xFF269B69), RoundedCornerShape(2.dp)))
                        }
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    itemsIndexed(data.rows.mapIndexed { i, row -> i to row }.filter { (_, row) ->
                        query.isBlank() || row.any { it.contains(query, true) }
                    }) { _, pair ->
                        val ri = pair.first
                        Row {
                            pair.second.forEachIndexed { ci, value ->
                                val password = data.columns.getOrNull(ci)?.let { it.contains("password", true) || it.contains("sandi", true) } == true
                                var reveal by remember(value, ri, ci) { mutableStateOf(false) }
                                Surface(color = MaterialTheme.colorScheme.surface, border = BorderStroke(0.7.dp, line),
                                    modifier = Modifier.width(columnWidths.getOrElse(ci) { width.value }.dp)
                                        .defaultMinSize(minHeight = 42.dp).clickable { edit = Triple(ri, ci, value) }) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (password && !reveal && value.isNotEmpty()) buildAnnotatedString { append("••••••••") } else highlightMatches(value, query),
                                            Modifier.weight(1f), softWrap = true, style = MaterialTheme.typography.bodySmall)
                                        if (password && value.isNotEmpty()) IconButton(onClick = { reveal = !reveal }, modifier = Modifier.size(25.dp)) {
                                            Icon(if (reveal) Icons.Default.VisibilityOff else Icons.Default.Visibility, null, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                                Spacer(Modifier.width(16.dp))
                            }
                            Surface(color = MaterialTheme.colorScheme.surface, border = BorderStroke(0.7.dp, line),
                                modifier = Modifier.width(36.dp).height(42.dp)) {
                                IconButton(onClick = {
                                    onChange(note.copy(data = data.copy(rows = data.rows.toMutableList().also { it.removeAt(ri) }),
                                        updated = System.currentTimeMillis()))
                                }) { Icon(Icons.Default.Delete, "Hapus baris", modifier = Modifier.size(15.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }
    previewAttachment?.let { item ->
        val imageBytes = remember(item.id) { try { Base64.getDecoder().decode(item.contentBase64) } catch (_: Exception) { ByteArray(0) } }
        val bitmap = remember(item.id) {
            if (imageBytes.isNotEmpty()) BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) else null
        }
        AlertDialog(
            onDismissRequest = { previewAttachment = null },
            title = { Text(item.name, maxLines = 2) },
            text = {
                if (bitmap != null) {
                    Image(bitmap = bitmap.asImageBitmap(), contentDescription = item.name,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit)
                } else {
                    Text("Foto tidak dapat dibaca atau formatnya tidak didukung.")
                }
            },
            confirmButton = { TextButton(onClick = { previewAttachment = null }) { Text("Tutup") } },
            dismissButton = { TextButton(onClick = { pendingAttachment = item; previewAttachment = null; saveAttachment.launch(item.name) }) { Text("Ekspor") } }
        )
    }
    if (showTaskDialog) {
        AlertDialog(onDismissRequest = { showTaskDialog = false }, title = { Text("Tambah tugas") },
            text = { OutlinedTextField(newTask, { newTask = it }, label = { Text("Nama tugas") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                if (newTask.isNotBlank()) onChange(note.copy(tasks = (note.tasks + TaskEntry(java.util.UUID.randomUUID().toString(), newTask.trim())).toMutableList(), updated = System.currentTimeMillis()))
                newTask = ""
                showTaskDialog = false
            }) { Text("Tambah") } },
            dismissButton = { TextButton(onClick = { showTaskDialog = false }) { Text("Batal") } })
    }
    if (edit != null) {
        val e = edit!!
        var value by remember(e) { mutableStateOf(e.third) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text("Edit sel") },
            text = { OutlinedTextField(value, { value = it }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = {
                val rows = data.rows.map { it.toMutableList() }.toMutableList()
                if (e.first in rows.indices && e.second in rows[e.first].indices) rows[e.first][e.second] = value
                onChange(note.copy(data = data.copy(rows = rows), updated = System.currentTimeMillis()))
                edit = null
            }) { Text("Simpan") } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Batal") } })
    }
    if (renameColumn != null) {
        val index = renameColumn!!
        AlertDialog(onDismissRequest = { renameColumn = null }, title = { Text("Ubah nama kolom") },
            text = { OutlinedTextField(renamedTitle, { renamedTitle = it }, label = { Text("Nama kolom") }) },
            confirmButton = { TextButton(onClick = {
                if (renamedTitle.isNotBlank() && index in data.columns.indices) {
                    val columns = data.columns.toMutableList(); columns[index] = renamedTitle.trim()
                    onChange(note.copy(data = data.copy(columns = columns), updated = System.currentTimeMillis()))
                }
                renameColumn = null
            }) { Text("Simpan") } },
            dismissButton = { TextButton(onClick = { renameColumn = null }) { Text("Batal") } })
    }
    if (columnDialog) {
        AlertDialog(onDismissRequest = { columnDialog = false }, title = { Text("Tambah kolom") },
            text = { OutlinedTextField(newColumn, { newColumn = it }, label = { Text("Nama kolom") }) },
            confirmButton = { TextButton(onClick = {
                if (newColumn.isNotBlank()) {
                    onChange(note.copy(data = data.copy(
                        columns = (data.columns + newColumn.trim()).toMutableList(),
                        rows = data.rows.map { (it + "").toMutableList() }.toMutableList()
                    ), updated = System.currentTimeMillis()))
                    newColumn = ""
                }
                columnDialog = false
            }) { Text("Tambah") } },
            dismissButton = { TextButton(onClick = { columnDialog = false }) { Text("Batal") } })
    }
}
