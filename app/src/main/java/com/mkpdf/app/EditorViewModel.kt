package com.mkpdf.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

class EditorViewModel(app:Application):AndroidViewModel(app) {
    private val repo=PdfRepository(app)
    private val _ui=MutableStateFlow(UiState())
    val ui=_ui.asStateFlow()
    private var searchJob:Job?=null
    /** The file the current document was opened from (or last saved to). Null means Save falls back to Save As. */
    private var sourceUri:Uri?=null
    /** True for a document that exists only in memory (for example a combined file): it must count as unsaved. */
    private var forceDirty=false
    /** Pages whose links were already fetched for the current document generation. */
    private val loadedLinkPages = mutableSetOf<Int>()
    /** True when the open document started life encrypted and is now an unprotected working copy. */
    private var decryptedCopy = false

    init { perform {repo.run {
        init()
        runCatching { saf.trimCache() }
        runCatching { saf.cleanOrphanCopies() }
        _ui.update {it.copy(recoveryAvailable=saf.recovery.isFile,recents=runCatching { saf.recents() }.getOrDefault(emptyList()))}
    }} }
    fun dismissError() {_ui.update {it.copy(error=null)}}
    fun dismissMessage() {_ui.update {it.copy(message=null)}}

    private fun perform(block:suspend ()->Unit) {
        if(_ui.value.busy)return
        viewModelScope.launch {
            _ui.update {it.copy(busy=true,error=null)}
            try {block()} catch(e:CancellationException){throw e}
            catch(e:Exception){_ui.update {it.copy(error=e.message?:"Operation failed")}}
            finally {_ui.update {it.copy(busy=false)}}
        }
    }

    private suspend fun publish(value:JSONObject,keepFields:Boolean=false) {
        val d=value.document().let {if(forceDirty)it.copy(dirty=true) else it}
        _ui.update {it.copy(doc=d,lines=emptyList(),fields=if(keepFields)it.fields else emptyList(),selection=emptyList())}
        try {repo.run {call("autosave",d)}}
        catch(e:Exception) {_ui.update {it.copy(error="Edit succeeded, but local recovery could not be saved: ${e.message}")}}
        // Load the form fields in the background so tapping a field works without a menu step.
        try {
            val loaded = repo.run { call("fields", d).formFields() }
            _ui.update { s ->
                val cur = s.doc
                if (cur != null && cur.handle == d.handle && cur.generation == d.generation) s.copy(fields = loaded) else s
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* A document without readable form fields still opens normally. */ }
        // Links are loaded lazily per visible page (see ensureLinks), never for the whole document.
        // A new generation invalidates whatever was cached for the previous one.
        _ui.update { it.copy(links = emptyList()) }
        loadedLinkPages.clear()
        search(_ui.value.query)
    }

    private suspend fun replace(value:JSONObject,unsaved:Boolean=false) {
        forceDirty=unsaved
        val old=_ui.value.doc
        searchJob?.cancel()
        publish(value)
        if(old!=null && old.handle!=value.getLong("handle"))repo.run {call("close",old);clearCache()}
    }

    fun newDocument()=perform {replace(repo.run {call("blank")});sourceUri=null}

    fun open(uri:Uri)=perform {
        try {
            val value=repo.run {
                val (name,file)=saf.stage(uri)
                try {val d=call("open",null,"path" to file.absolutePath,"name" to name);saf.persistRead(uri);d}
                finally {file.delete()}
            }
            decryptedCopy=false;replace(value);sourceUri=uri
            _ui.update { it.copy(passwordUri = null, recents = repo.saf.recents()) }
        } catch (e: Exception) {
            val msg = e.message ?: ""
            if (msg == "PASSWORD_REQUIRED" || msg == "WRONG_PASSWORD") {
                _ui.update { it.copy(passwordUri = uri, error = msg) }
            } else throw e
        }
    }

    /** Open a file from the home-screen history. Private copies open directly; SAF entries need their grant. */
    fun openRecent(entry: RecentFile) {
        val uri = runCatching { Uri.parse(entry.uri) }.getOrNull() ?: return
        if (entry.uri.startsWith("file://")) {
            val f = File(uri.path ?: return)
            if (!f.isFile) { forgetRecent(entry); return }
            perform {
                val value = repo.run { call("open", null, "path" to f.absolutePath, "name" to entry.name) }
                decryptedCopy = false; replace(value); sourceUri = null
                repo.saf.touchRecent(entry.uri)
                _ui.update { it.copy(recents = repo.saf.recents()) }
            }
            return
        }
        viewModelScope.launch {
            while (_ui.value.busy) delay(40)
            open(uri)
            while (_ui.value.busy) delay(40)
            if (_ui.value.doc != null) {
                repo.run { saf.touchRecent(entry.uri) }
                _ui.update { it.copy(recents = repo.saf.recents()) }
            }
        }
    }

    /** Forget one history entry. Never deletes the file. */
    fun forgetRecent(entry: RecentFile) {
        viewModelScope.launch {
            repo.run { saf.removeRecent(entry.uri) }
            _ui.update { it.copy(recents = repo.saf.recents()) }
        }
    }

    /** Forget the whole history. Never deletes any file. */
    fun clearHistory() {
        viewModelScope.launch {
            repo.run { saf.clearRecents() }
            _ui.update { it.copy(recents = repo.saf.recents(), message = "Recent files history cleared. Your files were not deleted.") }
        }
    }

/** Prepare a recent file for sharing or printing, then hand the ready copy to the UI. The UI owns the Activity context. */
    private fun prepareRecent(entry: RecentFile, onReady: (File, String) -> Unit) {
        val ctx = getApplication<Application>()
        perform {
            val src = repo.run { saf.fileOf(entry) } ?: throw IllegalStateException("That file is no longer available.")
            try {
                val copy = PrintHelper.copyForShare(ctx, src, entry.name)
                onReady(copy, entry.name)
            } finally { if (!entry.uri.startsWith("file://")) src.delete() }
        }
    }

    fun shareRecent(entry: RecentFile, onReady: (File) -> Unit) = prepareRecent(entry) { file, _ -> onReady(file) }
    fun printRecent(entry: RecentFile, onReady: (File, String) -> Unit) = prepareRecent(entry, onReady)

    /** Collect properties from SAF only; never opens the document. */
    fun loadProperties(entry: RecentFile) {
        perform {
            val uri = runCatching { Uri.parse(entry.uri) }.getOrNull()
            val mod = if (uri != null && !entry.uri.startsWith("file://")) repo.run { saf.modified(uri) } else 0L
            val loc = repo.run { saf.location(entry) }
            _ui.update { it.copy(properties = FileProperties(entry.name, entry.size, entry.openedAt, mod, loc)) }
        }
    }

    fun dismissProperties() { _ui.update { it.copy(properties = null) } }

    fun recover()=perform {
        val d=repo.run {call("open",null,"path" to saf.recovery.absolutePath,"name" to "Recovered.pdf")}
        replace(d);sourceUri=null;_ui.update {it.copy(recoveryAvailable=false)}
    }

    fun edit(op:String,vararg args:Pair<String,Any?>) {
        val d=_ui.value.doc?:return
        searchJob?.cancel()
        perform {publish(repo.run {call(op,d,*args)})}
    }

    fun importPdf(uri:Uri,at:Int,pages:List<Int>?=null) {
        val d=_ui.value.doc?:return
        perform {
            val value=repo.run {
                val (name,file)=saf.stage(uri)
                try {call("insert_pdf",d,"path" to file.absolutePath,"name" to name,"at" to at,"pages" to pages)}
                finally {file.delete()}
            };publish(value)
        }
    }

    /** Place a signature image on the given page at the specified rect (in PDF points). One undo step. */
    fun placeSignature(page: Int, bitmap: Bitmap, rect: List<Double>) {
        val d = _ui.value.doc ?: return
        // Counter-rotate the bitmap so the engine places it upright in user space,
        // matching the upright preview the user saw on the rotated display.
        val pageRot = ((d.pages.getOrNull(page)?.rotation ?: 0) % 360 + 360) % 360
        val export = if (pageRot == 0) bitmap else rotateBitmap(bitmap, (360 - pageRot) % 360)
        perform {
            val value = repo.run {
                val file = saf.tempInput(".png")
                try {
                    val ok = file.outputStream().use { out ->
                        export.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    if (!ok) throw IllegalStateException("Could not write signature image")
                    call("add_image", d, "page" to page, "path" to file.absolutePath, "name" to "signature.png", "rect" to rect)
                } finally {
                    file.delete()
                }
            }
            publish(value)
        }
    }

    private fun rotateBitmap(src: Bitmap, degrees: Int): Bitmap {
        val m = android.graphics.Matrix()
        m.postRotate(degrees.toFloat())
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }
    fun importImage(uri:Uri,page:Int,rect:List<Double>?,asPage:Boolean) {
        val d=_ui.value.doc?:return
        perform {
            val value=repo.run {
                val (name,file)=saf.stage(uri)
                try {call(if(asPage)"image_page" else "add_image",d,"path" to file.absolutePath,"name" to name,
                    "page" to page,"at" to (page+1),"rect" to rect)} finally {file.delete()}
            };publish(value)
        }
    }

    fun combine(uris:List<Uri>)=perform {
        if(uris.size<2)throw IllegalArgumentException("Select at least two PDFs")
        val value=repo.run {
            val staged=mutableListOf<Pair<String,File>>()
            try {
                uris.forEach {staged+=saf.stage(it)}
                call("combine",null,"inputs" to staged.map {(name,file)->obj("name" to name,"path" to file.absolutePath)})
            } finally {staged.forEach {it.second.delete()}}
        };replace(value);sourceUri=null
    }

    /** Combine the chosen files with the current document (including its unsaved edits), before or after it. */
    fun combineWithCurrent(uris:List<Uri>,before:Boolean) {
        val d=_ui.value.doc?:return
        perform {
            if(uris.isEmpty())throw IllegalArgumentException("Select at least one PDF")
            val value=repo.run {
                val snap=call("snapshot",d)
                val current=obj("name" to d.name,"path" to snap.getString("path"))
                val staged=mutableListOf<Pair<String,File>>()
                try {
                    uris.forEach {staged+=saf.stage(it)}
                    val picked=staged.map {(name,file)->obj("name" to name,"path" to file.absolutePath)}
                    call("combine",null,"inputs" to if(before)picked+current else listOf(current)+picked)
                } finally {staged.forEach {it.second.delete()}}
            }
            replace(value);sourceUri=null
        }
    }

    fun saveAs(uri:Uri) {
        val d=_ui.value.doc?:return
        perform {
            val value=repo.run {
                val snap=call("snapshot",d)
                saf.write(uri,File(snap.getString("path")))
                call("mark_saved",d).also {forceDirty=false}
            };publish(value);sourceUri=uri
            _ui.update {it.copy(message=if(decryptedCopy)
                "Saved a copy. Password protection may still apply; the original file was not changed."
                else "Saved a PDF copy. Original source was not overwritten.")}
            decryptedCopy=false
        }
    }

    /** Save to the file the document came from; if that is not possible, ask the UI to open Save As. */
    fun saveInPlace(onFallback:()->Unit) {
        val d=_ui.value.doc?:return
        val uri=sourceUri
        if(uri==null){onFallback();return}
        if(_ui.value.busy)return
        viewModelScope.launch {
            _ui.update {it.copy(busy=true,error=null)}
            var failed=false
            try {
                val value=repo.run {
                    val snap=call("snapshot",d)
                    saf.write(uri,File(snap.getString("path")))
                    call("mark_saved",d).also {forceDirty=false}
                }
                publish(value)
                _ui.update {it.copy(message="Saved.")}
            } catch(e:CancellationException){throw e}
            catch(e:Exception){failed=true;sourceUri=null}
            finally {_ui.update {it.copy(busy=false)}}
            if(failed)onFallback()
        }
    }

    fun deletePages(pages:List<Int>) {
        val d=_ui.value.doc?:return
        searchJob?.cancel()
        perform {
            var current=d
            var last:JSONObject?=null
            // Delete from the highest page down so the remaining page numbers stay valid.
            for(p in pages.sortedDescending()) {
                val value=repo.run {call("delete",current,"page" to p)}
                current=value.document();last=value
            }
            last?.let {publish(it)}
        }
    }

    /** Write one PDF per range (0-based, inclusive) into the chosen folder. */
    fun splitRanges(tree:Uri,ranges:List<IntRange>) {
        val d=_ui.value.doc?:return
        perform {
            var count=0
            try {
                repo.run {
                    val base=d.name.substringBeforeLast('.')
                    for(r in ranges) {
                        coroutineContext.ensureActive()
                        val out=call("extract",d,"pages" to r.toList())
                        val label=if(r.first==r.last)"${r.first+1}" else "${r.first+1}-${r.last+1}"
                        val dest=saf.child(tree,"$base-$label.pdf")
                        saf.write(dest,File(out.getString("path")));count++
                    }
                }
                _ui.update {it.copy(message="Wrote $count PDF files.")}
            }catch(e:Exception){throw IllegalStateException("Split stopped after $count files: $count",e)}
        }
    }

    /** Rotate every page of the document by 90, 180 or 270 degrees clockwise, as one undo step. */
    fun rotateAll(degrees:Int) {
        val d=_ui.value.doc?:return
        searchJob?.cancel()
        perform {publish(repo.run {call("rotate",d,"pages" to d.pages.indices.toList(),"degrees" to degrees)})}
    }

    /** Close the current document and go back to the start screen. Also removes the local recovery copy. */
    fun closeDocument() {
        val d=_ui.value.doc?:return
        searchJob?.cancel()
        perform {
            repo.run {call("close",d);clearCache();saf.recovery.delete()}
            sourceUri=null
            decryptedCopy=false
            _ui.update {it.copy(doc=null,query="",hits=emptyList(),selectedHit=-1,searching=false,
                lines=emptyList(),fields=emptyList(),recoveryAvailable=false,passwordUri=null,links=emptyList(),selection=emptyList())}
		loadedLinkPages.clear()
        }
    }

    /** Open a PDF another app handed to MKpdf. A private copy is kept so it can be reopened from Recent files. */
    fun openExternal(uri:Uri)=perform {
        try {
            val value=repo.run {
                val (name,file)=saf.stage(uri)
                try {
                    val d=call("open",null,"path" to file.absolutePath,"name" to name)
                    // Other apps grant only temporary access, so keep our own copy for the history list.
                    saf.rememberExternal(file,name)
                    d
                } finally {file.delete()}
            }
            decryptedCopy=false;replace(value);sourceUri=null
            _ui.update { it.copy(passwordUri = null, recents = repo.saf.recents()) }
        } catch (e: Exception) {
            val msg = e.message ?: ""
            if (msg == "PASSWORD_REQUIRED" || msg == "WRONG_PASSWORD") {
                _ui.update { it.copy(passwordUri = uri, error = msg) }
            } else throw e
        }
    }

    fun openWithPassword(uri: Uri, password: String) = perform {
        try {
            val value = repo.run {
                val (name, file) = saf.stage(uri)
                val opened = try {
                    call("open", null, "path" to file.absolutePath, "name" to name, "password" to password)
                } finally {
                    file.delete()
                }
                val encrypted = opened.document()
                val copy = try {
                    val snap = call("snapshot", encrypted)
                    call("open", null, "path" to snap.getString("path"), "name" to name)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { null }
                if (copy != null) {
                    runCatching { call("close", encrypted); clearCache() }
                    copy
                } else {
                    opened   // fall back to the encrypted document instead of losing the file
                }
            }
            decryptedCopy = true
            replace(value)
            sourceUri = null
            _ui.update { it.copy(passwordUri = null,
                message = "This PDF's protection is not fully supported yet. Pages may appear blank. Your original file is never modified.") }
        } catch (e: Exception) {
            val msg = e.message ?: ""
            if (msg == "PASSWORD_REQUIRED" || msg == "WRONG_PASSWORD") {
                _ui.update { it.copy(passwordUri = uri, error = msg) }
            } else throw e
        }
    }

    fun clearPasswordPrompt() {
        _ui.update { it.copy(passwordUri = null, error = null) }
    }

    /** Called when the user taps a link. Internal links jump immediately; external ones are exposed for confirmation. */
    fun onLinkTapped(link: PdfLink) {
        if (link.kind == "page") {
            val targetPage = link.target.toIntOrNull() ?: return
            _ui.update { it.copy(message = "GoToPage:$targetPage") }
        } else {
            _ui.update { it.copy(message = "OpenLink:${link.target}") }
        }
    }

    // ---------------------------------------------------------------------
    // Text selection. A selection is a list of per-page slices, so it can
    // span several pages. Live drag calls bypass the busy gate (read-only).
    // ---------------------------------------------------------------------

    private fun sameDoc(d: Document): Boolean {
        val cur = _ui.value.doc ?: return false
        return cur.handle == d.handle && cur.generation == d.generation
    }

    fun selectAt(page: Int, x: Float, y: Float) {
        val d = _ui.value.doc ?: return
        perform {
            val result = repo.run {
                call("select_at", d, "page" to page, "x" to x.toDouble(), "y" to y.toDouble())
            }
            if (sameDoc(d)) _ui.update { it.copy(selection = result.selectionList(page)) }
        }
    }

    fun selectRange(page: Int, start: Int, end: Int) {
        val d = _ui.value.doc ?: return
        if (end <= start) { clearSelection(); return }
        perform {
            val result = repo.run {
                call("select_range", d, "page" to page, "start" to start, "end" to end)
            }
            if (sameDoc(d)) _ui.update { it.copy(selection = result.selectionList(page)) }
        }
    }

    /** Select every glyph on the given page (Google-Drive style: current page, not the document). */
    fun selectAll(page: Int) {
        val d = _ui.value.doc ?: return
        perform {
            val result = repo.run { call("select_page", d, "page" to page) }
            if (sameDoc(d)) _ui.update { it.copy(selection = result.selectionList(page)) }
        }
    }

    /** Live extension while a handle is dragged. The focus may sit on ANY page. */
    suspend fun extendSelection(anchorPage: Int, anchorGlyph: Int, page: Int, x: Float, y: Float) {
        val d = _ui.value.doc ?: return
        try {
            val result = repo.run {
                call("select_span_to", d, "anchor_page" to anchorPage, "anchor_glyph" to anchorGlyph,
                    "page" to page, "x" to x.toDouble(), "y" to y.toDouble())
            }
            if (!sameDoc(d)) return
            val pages = result.selectionPages()
            if (pages.isNotEmpty()) _ui.update { it.copy(selection = pages) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* keep the previous selection if the engine hiccups mid-drag */ }
    }

    /** Exact span used when a drag ends outside any page (gap, margin, past the last page). */
    suspend fun selectSpan(startPage: Int, start: Int, endPage: Int, end: Int) {
        val d = _ui.value.doc ?: return
        try {
            val result = repo.run {
                call("select_span", d, "start_page" to startPage, "start" to start,
                    "end_page" to endPage, "end" to end)
            }
            if (!sameDoc(d)) return
            val pages = result.selectionPages()
            if (pages.isNotEmpty()) _ui.update { it.copy(selection = pages) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { }
    }

    /** Nearest glyph index on a page, or -1 when the page has no text layer. */
    suspend fun glyphAt(page: Int, x: Float, y: Float): Int {
        val d = _ui.value.doc ?: return -1
        return try {
            repo.run {
                call("glyph_at", d, "page" to page, "x" to x.toDouble(), "y" to y.toDouble()).getInt("index")
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { -1 }
    }

    fun clearSelection() {
        _ui.update { it.copy(selection = emptyList()) }
    }

    fun copySelection() {
        val parts = _ui.value.selection
        if (parts.isEmpty()) return
        val text = parts.sortedBy { it.page }.joinToString("\n") { it.text }
        val clipboard = getApplication<Application>().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("MKpdf", text))
        _ui.update { it.copy(message = "Copied", selection = emptyList()) }
    }

    // ---------------------------------------------------------------------

    /** Make a temporary copy of the current document (with unsaved edits) for printing or sharing. */
    fun prepareCopy(onReady:(File,String,Int)->Unit) {
        val d=_ui.value.doc?:return
        val ctx=getApplication<Application>()
        perform {
            val file=repo.run {
                val snap=call("snapshot",d)
                PrintHelper.copyForShare(ctx,File(snap.getString("path")),d.name)
            }
            onReady(file,d.name,d.pages.size)
        }
    }

    /** Combine the given files, in order, into a new unsaved document. */
    fun combineFiles(uris:List<Uri>)=perform {
        if(uris.size<2)throw IllegalArgumentException("Select at least two PDFs")
        if(uris.size>32)throw IllegalArgumentException("Combine up to 32 files at once")
        val value=repo.run {
            val staged=mutableListOf<Pair<String,File>>()
            try {
                uris.forEach {staged+=saf.stage(it)}
                call("combine",null,"inputs" to staged.map {(name,file)->obj("name" to name,"path" to file.absolutePath)})
            } finally {staged.forEach {it.second.delete()}}
        }
        replace(value,true);sourceUri=null
    }

    /** Add other files to the OPEN document (before or after it, in the order given; null marks the open document). Each file is one undo step. */
    fun combineIntoOpen(items:List<Uri?>) {
        val d0=_ui.value.doc?:return
        val idx=items.indexOf(null)
        if(idx<0||items.size<2)return
        if(items.size>32){_ui.update {it.copy(error="Combine up to 32 files at once")};return}
        val before=items.subList(0,idx).filterNotNull()
        val after = items.subList(idx + 1, items.size).filterNotNull()
        searchJob?.cancel()
        perform {
            var cur=d0
            var last:JSONObject?=null
            // Files that go before the open document are inserted at the start, the last of them first.
            for(u in before.asReversed()) {
                val v=repo.run {
                    val (name,file)=saf.stage(u)
                    try {call("insert_pdf",cur,"path" to file.absolutePath,"name" to name,"at" to 0,"pages" to null)}
                    finally {file.delete()}
                }
                cur=v.document();last=v
            }
            for(u in after) {
                val at=cur.pages.size
                val v=repo.run {
                    val (name,file)=saf.stage(u)
                    try {call("insert_pdf",cur,"path" to file.absolutePath,"name" to name,"at" to at,"pages" to null)}
                    finally {file.delete()}
                }
                cur=v.document();last=v
            }
            last?.let {publish(it)}
            sourceUri=null
        }
    }
    /** Fetch a page's links once, when the page actually becomes visible. Read-only: no busy gate. */
    fun ensureLinks(page: Int) {
        val d = _ui.value.doc ?: return
        if (page < 0 || page >= d.pages.size) return
        if (!loadedLinkPages.add(page)) return   // already requested for this generation
        viewModelScope.launch {
            try {
                val links = repo.run { call("links", d, "page" to page).pdfLinks() }
                if (!sameDoc(d)) return@launch
                _ui.update { s -> s.copy(links = s.links.filter { it.page != page } + links) }
            } catch (e: CancellationException) {
                loadedLinkPages.remove(page)
                throw e
            } catch (_: Exception) {
                loadedLinkPages.remove(page)   // allow a retry when the page is seen again
            }
        }
    }

    /** Called by the viewer for the pages currently on screen. */
    fun ensureLinksFor(pages: List<Int>) { pages.forEach(::ensureLinks) }

    /** Rotate only the chosen pages, as one undo step. */
    fun rotatePages(pages: List<Int>, degrees: Int) {
        val d = _ui.value.doc ?: return
        if (pages.isEmpty()) return
        searchJob?.cancel()
        perform { publish(repo.run { call("rotate", d, "pages" to pages, "degrees" to degrees) }) }
    }

    /** Move one page to a new position, as one undo step. */
    fun movePage(from: Int, to: Int) {
        val d = _ui.value.doc ?: return
        if (from == to || from < 0 || to < 0 || from >= d.pages.size || to >= d.pages.size) return
        searchJob?.cancel()
        perform { publish(repo.run { call("move", d, "page" to from, "to" to to) }) }
    }

    /** Write ONE PDF containing the chosen pages, in document order, into the picked folder. */
    fun extractPages(tree: Uri, pages: List<Int>) {
        val d = _ui.value.doc ?: return
        if (pages.isEmpty()) return
        perform {
            repo.run {
                val out = call("extract", d, "pages" to pages)
                val base = d.name.substringBeforeLast('.')
                val label = if (pages.size == 1) "${pages.first() + 1}" else "${pages.size}-pages"
                saf.write(saf.child(tree, "$base-$label.pdf"), File(out.getString("path")))
            }
            _ui.update { it.copy(message = "Extracted ${pages.size} page(s) to a new PDF.") }
        }
    }

    /** Save each chosen page as a JPEG image in the picked folder. */
    fun exportJpeg(tree: Uri, pages: List<Int>) {
        val d = _ui.value.doc ?: return
        if (pages.isEmpty()) return
        perform {
            var count = 0
            val base = d.name.substringBeforeLast('.')
            for (p in pages) {
                coroutineContext.ensureActive()
                val bmp = repo.run { render(d, p, 1600) }
                val tmp = File(getApplication<Application>().cacheDir, "export.jpg")
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                repo.saf.write(repo.saf.child(tree, "$base-${p + 1}.jpg", "image/jpeg"), tmp)
                tmp.delete()
                count++
            }
            _ui.update { it.copy(message = "Saved $count JPEG image(s).") }
        }
    }

    fun loadLines(page:Int) {
        val d=_ui.value.doc?:return
        perform {
            val lines=repo.run {call("lines",d,"page" to page).getJSONArray("lines").objects().map {
                TextLine(it.getInt("index"),it.getString("text"),it.getBoolean("editable"))
            }}
            _ui.update {it.copy(lines=lines)}
        }
    }

    fun loadFields() {
        val d=_ui.value.doc?:return
        perform {val fields=repo.run {call("fields",d).formFields()};_ui.update {it.copy(fields=fields)}}
    }

    fun setField(name:String,value:Any?) {
        viewModelScope.launch {
            // Another operation (for example the previous field's autosave) may still be running: wait instead of dropping the edit.
            while(_ui.value.busy) delay(40)
            val d=_ui.value.doc?:return@launch
            perform {
                val result=repo.run {call("set_field",d,"name" to name,"value" to value)}
                publish(result,keepFields=true)
            }
        }
    }

    suspend fun render(d:Document,page:Int,width:Int):Bitmap=repo.run {render(d,page,width)}

    /** Normalize Arabic query for better matching (remove tashkeel + unify letter forms). */
    private fun normalizeArabic(text: String): String {
        return text
            .replace(Regex("[\u064B-\u065F\u0670]"), "") // tashkeel
            .replace("أ", "ا")
            .replace("إ", "ا")
            .replace("آ", "ا")
            .replace("ة", "ه")
            .replace("ى", "ي")
            .replace("ؤ", "و")
            .replace("ئ", "ي")
    }

    fun search(query:String) {
        searchJob?.cancel()
        _ui.update {it.copy(query=query,hits=emptyList(),selectedHit=-1,searching=false)}
        val d=_ui.value.doc?:return
        if(query.isBlank())return
        searchJob=viewModelScope.launch {
            delay(180)
            _ui.update {it.copy(searching=true)}
            try {
            // Search BOTH the original query and its normalized form, then merge without duplicates.
            // This keeps every match that used to work and adds the ones normalization unlocks.
            val queries = listOf(query, normalizeArabic(query)).distinct()
                for(page in d.pages.indices) {
                    coroutineContext.ensureActive()
                    val seen = HashSet<Int>()
                    val results = mutableListOf<Hit>()
                    for (q in queries) {
                        coroutineContext.ensureActive()
                        repo.run { call("search_page", d, "page" to page, "query" to q) }
                            .getJSONArray("hits").objects().forEach { h ->
                                val start = h.getInt("start")
                                if (seen.add(start)) {
                                    val rs = h.getJSONArray("rects")
                                    results += Hit(h.getInt("page"), start, (0 until rs.length()).map { rs.getJSONArray(it).rect() })
                                }
                            }
                    }
                    results.sortBy { it.start }
                    coroutineContext.ensureActive()
                    if(_ui.value.doc?.generation!=d.generation || _ui.value.doc?.handle!=d.handle)return@launch
                    _ui.update {it.copy(hits=it.hits+results)}
                    // Let rendering and edits use the worker between page searches.
                    delay(1)
                    if(_ui.value.hits.size>=10_000){_ui.update {it.copy(message="Search stopped at 10,000 matches; refine the query.")};break}
                }
            } catch(e:CancellationException){throw e}
            catch(e:Exception){_ui.update {it.copy(error="Search failed: ${e.message}")}}
            finally {if(_ui.value.query==query)_ui.update {it.copy(searching=false)}}
        }
    }

    fun navigateHit(delta:Int) {
        _ui.update {s -> if(s.hits.isEmpty())s else s.copy(selectedHit=if(s.selectedHit<0)0 else (s.selectedHit+delta+s.hits.size)%s.hits.size)}
    }

    override fun onCleared() {
        val d=_ui.value.doc
        // A separate scope allows native close after viewModelScope has been cancelled.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            repo.run {d?.let {call("close",it)};clearCache()}
        }
        super.onCleared()
    }
}
