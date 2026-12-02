package com.gpic.android.data.upload

import android.content.Context
import android.util.Log
import com.gpic.android.data.albums.IndexedMedia
import com.gpic.android.data.albums.MediaIndex
import com.gpic.android.data.api.GooglePhotosApi
import com.gpic.android.data.auth.Credential
import com.gpic.android.data.cache.AccountState
import com.gpic.android.data.cache.CheckedCache
import com.gpic.android.data.cache.UploadCache
import com.gpic.android.data.cache.UploadHistory
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.ProgressTracker
import com.gpic.android.data.progress.TargetUploadSummary
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.util.Perf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Port of gphotos/upload.py UploadManager
 * Uses coroutines + semaphore for concurrency, over any [MediaSource] (no temp copies for repeatable sources).
 * Supports sequential multi-target uploads with single-pass hashing/sniffing and all-target delete gating.
 */
class UploadManager(
    private val context: Context,
    private val targets: List<UploadTarget>,
    private val threads: Int = 3,
    private val force: Boolean = false,
    private val saver: Boolean = false,
    private val useQuota: Boolean = false,
    private val deleteAfter: Boolean = false,
    /** Maps a list item to its byte source; camera files need the live camera link. */
    private val sourceFor: (DjiFile) -> MediaSource = { it.defaultSource(context) },
    /** Optional batch deleter (e.g. WiFi camera) invoked once after all targets confirm eligible files. */
    private val batchDeleter: ((List<DjiFile>) -> Map<String, String?>)? = null,
) {
    internal var apiFactory: (Credential) -> GooglePhotosApi = { cred ->
        GooglePhotosApi(
            authString = cred.authString,
            language = cred.language,
            saverMode = saver,
            useQuota = useQuota,
            accountId = cred.accountId,
        )
    }

    constructor(
        context: Context,
        credential: Credential,
        threads: Int = 3,
        force: Boolean = false,
        saver: Boolean = false,
        useQuota: Boolean = false,
        deleteAfter: Boolean = false,
        sourceFor: (DjiFile) -> MediaSource = { it.defaultSource(context) },
        batchDeleter: ((List<DjiFile>) -> Map<String, String?>)? = null,
    ) : this(
        context = context,
        targets = listOf(UploadTarget(credential)),
        threads = threads,
        force = force,
        saver = saver,
        useQuota = useQuota,
        deleteAfter = deleteAfter,
        sourceFor = sourceFor,
        batchDeleter = batchDeleter,
    )

    internal constructor(
        context: Context,
        targets: List<UploadTarget>,
        threads: Int = 3,
        force: Boolean = false,
        saver: Boolean = false,
        useQuota: Boolean = false,
        deleteAfter: Boolean = false,
        sourceFor: (DjiFile) -> MediaSource = { it.defaultSource(context) },
        batchDeleter: ((List<DjiFile>) -> Map<String, String?>)? = null,
        apiFactory: (Credential) -> GooglePhotosApi,
    ) : this(context, targets, threads, force, saver, useQuota, deleteAfter, sourceFor, batchDeleter) {
        this.apiFactory = apiFactory
    }

    @Volatile private var activeApi: GooglePhotosApi? = null
    private val accountState = AccountState.from(context).also {
        it.migrateIfNeeded(targets.firstOrNull()?.credential?.accountId)
    }

    val progress = ProgressTracker()
    private val _results = mutableListOf<UploadResult>()
    val results: List<UploadResult> get() = _results

    private val _targetResults = mutableListOf<TargetUploadResult>()
    val targetResults: List<TargetUploadResult> get() = _targetResults.toList()

    private val _events = MutableStateFlow<UploadEvent?>(null)
    val events: StateFlow<UploadEvent?> = _events

    private val _progressFlow = MutableStateFlow<Map<String, FileProgress>>(emptyMap())
    val progressFlow: StateFlow<Map<String, FileProgress>> = _progressFlow

    private val _runProgressFlow = MutableStateFlow<Map<String, FileProgress>>(emptyMap())
    val runProgressFlow: StateFlow<Map<String, FileProgress>> = _runProgressFlow

    private val _targetSummariesFlow = MutableStateFlow<List<TargetUploadSummary>>(emptyList())
    val targetSummariesFlow: StateFlow<List<TargetUploadSummary>> = _targetSummariesFlow

    private val _activeTargetFlow = MutableStateFlow<String?>(null)
    val activeTargetFlow: StateFlow<String?> = _activeTargetFlow

    @Volatile private var cancelled = false
    private val perf = Perf()

    @Volatile private var progressDirty = false
    @Volatile private var activeTargetTrackers: List<Pair<UploadTarget, ProgressTracker>> = emptyList()
    @Volatile private var activeSortedFiles: List<DjiFile> = emptyList()
    @Volatile private var runningTargetId: String? = null
    private val finishedTargetSummaries = ConcurrentHashMap<String, TargetUploadSummary>()
    private val deletedAggregateInfo = ConcurrentHashMap<String, Pair<Boolean, String>>()

    val totalBytesUploaded: Long
        get() = if (activeTargetTrackers.size <= 1) {
            progress.files.values.sumOf { it.bytesUploaded }
        } else {
            activeTargetTrackers.sumOf { (_, t) -> t.files.values.sumOf { it.bytesUploaded } }
        }

    /**
     * Marks progress changed. The copy for the UI is made by a ticker in [start] a few times a second: a
     * snapshot copies every row, and per-step emits made big batches (thousands of WhatsApp photos) quadratic.
     */
    private fun emitProgress() {
        progressDirty = true
    }

    private fun publishProgress() = perf.time("emit") {
        progressDirty = false
        val trackers = activeTargetTrackers
        if (trackers.size <= 1) {
            val snap = progress.snapshot()
            _progressFlow.value = snap
            _runProgressFlow.value = snap
            trackers.firstOrNull()?.let { (target, tracker) ->
                val accountId = target.credential.accountId
                val finished = finishedTargetSummaries[accountId]
                _targetSummariesFlow.value = listOf(
                    finished ?: trackerSummary(target, tracker, isRunning = runningTargetId == accountId, isPending = false),
                )
            }
            return@time
        }

        val runSnap = LinkedHashMap<String, FileProgress>()
        val summaries = ArrayList<TargetUploadSummary>(trackers.size)
        for ((target, tracker) in trackers) {
            val accountId = target.credential.accountId
            val tSnap = tracker.snapshot()
            for ((fileKey, fp) in tSnap) {
                runSnap["$accountId::$fileKey"] = fp
            }
            val finished = finishedTargetSummaries[accountId]
            summaries += finished ?: trackerSummary(
                target = target,
                tracker = tracker,
                isRunning = runningTargetId == accountId,
                isPending = runningTargetId != accountId && !finishedTargetSummaries.containsKey(accountId),
            )
        }

        val aggSnap = LinkedHashMap<String, FileProgress>(activeSortedFiles.size)
        for (file in activeSortedFiles) {
            val perTarget = trackers.mapNotNull { (_, tracker) -> tracker.files[file.key]?.copy() }
            if (perTarget.isNotEmpty()) {
                val agg = aggregateFileProgress(file, perTarget, deletedAggregateInfo[file.key])
                aggSnap[file.key] = agg
            }
        }
        _runProgressFlow.value = runSnap
        _progressFlow.value = aggSnap
        _targetSummariesFlow.value = summaries
    }

    sealed class UploadEvent {
        data class FileProgressEvent(val fp: FileProgress) : UploadEvent()
        data class BatchStart(val total: Int, val totalBytes: Long) : UploadEvent()
        object UploadDone : UploadEvent()
        data class FileResult(val result: UploadResult) : UploadEvent()
    }

    companion object {
        fun autoThreads(sizes: List<Long>): Int {
            if (sizes.isEmpty()) return 3
            val count = sizes.size
            val total = sizes.sum()
            val avg = if (count > 0) total / count else 0L
            val biggest = sizes.maxOrNull() ?: 0L
            var score = 4
            when {
                avg > 500_000_000 -> score -= 2
                avg > 50_000_000 -> {}
                avg > 5_000_000 -> score += 2
                else -> score += 4
            }
            if (biggest > 5_000_000_000) score = maxOf(score - 1, 1)
            else if (biggest > 1_000_000_000) score = maxOf(score - 1, 2)
            when {
                count >= 100 -> score += 2
                count >= 50 -> score += 1
                count <= 3 && avg > 100_000_000 -> score = minOf(score, 2)
            }
            return score.coerceIn(1, 12)
        }

        /**
         * Returns the subset of [targets] (each narrowed to its failed/cancelled/unattempted [DjiFile.key]s)
         * that still need retrying based on [targetResults]. Rejected and succeeded items are excluded.
         */
        fun retryTargetsFor(
            targets: List<UploadTarget>,
            files: List<DjiFile>,
            targetResults: List<TargetUploadResult>,
        ): List<UploadTarget> {
            val resultsByAccount = targetResults.associateBy { it.accountId }
            return targets.mapNotNull { target ->
                val pool = if (target.fileKeys == null) files else files.filter { it.key in target.fileKeys }
                if (pool.isEmpty()) return@mapNotNull null
                val targetResult = resultsByAccount[target.credential.accountId]
                    ?: return@mapNotNull UploadTarget(target.credential, pool.mapTo(LinkedHashSet()) { it.key })
                val byPath = targetResult.results.associateBy { it.filePath }
                val retryKeys = pool.mapNotNullTo(LinkedHashSet()) { f ->
                    val r = byPath[f.key]
                    when {
                        r == null -> f.key
                        r.success || r.rejected -> null
                        else -> f.key
                    }
                }
                if (retryKeys.isEmpty()) null else UploadTarget(target.credential, retryKeys)
            }
        }
    }

    fun cancel() {
        cancelled = true
        activeApi?.cancel()
    }

    suspend fun start(files: List<DjiFile>) = withContext(Dispatchers.IO) {
        cancelled = false
        _results.clear()
        _targetResults.clear()
        finishedTargetSummaries.clear()
        deletedAggregateInfo.clear()
        progress.reset()
        _activeTargetFlow.value = null

        val activeTargets = normalizeTargets(targets)
        val sortedFiles = files.sortedBy { it.sizeBytes }
        activeSortedFiles = sortedFiles

        if (activeTargets.isEmpty() || sortedFiles.isEmpty()) {
            activeTargetTrackers = emptyList()
            _progressFlow.value = emptyMap()
            _runProgressFlow.value = emptyMap()
            _targetSummariesFlow.value = emptyList()
            _events.value = UploadEvent.BatchStart(0, 0L)
            _events.value = UploadEvent.UploadDone
            return@withContext
        }

        val multiTarget = activeTargets.size > 1
        // Pre-populate per-target progress trackers so combined totalFiles & totalBytes stay monotonic.
        val trackers: List<Pair<UploadTarget, ProgressTracker>> = activeTargets.map { target ->
            val targetFiles = filesForTarget(target, sortedFiles)
            val tracker = if (!multiTarget) progress else ProgressTracker()
            if (multiTarget) {
                targetFiles.forEach { f ->
                    progress.addFile("${target.credential.accountId}::${f.key}", f.sizeBytes, f.displayName)
                }
            }
            targetFiles.forEach { f -> tracker.addFile(f.key, f.sizeBytes, f.displayName) }
            target to tracker
        }
        activeTargetTrackers = trackers
        publishProgress()
        _events.value = UploadEvent.BatchStart(progress.totalFiles, progress.totalBytes)

        // Probe initial sources once so we can stage any single-pass sources when targeting 2+ accounts.
        val initialSources = sortedFiles.associate { it.key to sourceFor(it) }
        val stagedFilesToClean = mutableListOf<File>()
        val stagedSourcesByKey = ConcurrentHashMap<String, MediaSource>()
        val singlePassStageErrors = ConcurrentHashMap<String, String>()

        if (multiTarget) {
            val singlePassFiles = sortedFiles.filter { f ->
                initialSources[f.key]?.singlePass == true &&
                    activeTargets.count { it.fileKeys == null || f.key in it.fileKeys } > 1
            }
            if (singlePassFiles.isNotEmpty()) {
                val stageDir = File(context.cacheDir, "multi-target-staging").apply { mkdirs() }
                for (file in singlePassFiles) {
                    if (cancelled) {
                        singlePassStageErrors[file.key] = "Cancelled"
                        continue
                    }
                    val orig = initialSources[file.key]!!
                    val readableErr = orig.checkReadable()
                    if (readableErr != null) {
                        singlePassStageErrors[file.key] = readableErr
                        continue
                    }
                    try {
                        val tmp = File(stageDir, "${System.nanoTime()}_${sanitizeFilename(orig.displayName)}")
                        stagedFilesToClean += tmp
                        orig.open(0).use { input ->
                            FileOutputStream(tmp).use { output ->
                                val buf = ByteArray(256 * 1024)
                                while (true) {
                                    if (cancelled) throw RuntimeException("Upload cancelled")
                                    val r = input.read(buf)
                                    if (r == -1) break
                                    output.write(buf, 0, r)
                                }
                            }
                        }
                        if (orig.lastModifiedMs > 0) tmp.setLastModified(orig.lastModifiedMs)
                        stagedSourcesByKey[file.key] = StagedSinglePassSource(orig, tmp)
                    } catch (e: Exception) {
                        singlePassStageErrors[file.key] = e.message ?: "Failed to stage ${orig.displayName}"
                    }
                }
            }
        }

        fun resolveSourceForTarget(file: DjiFile): MediaSource =
            stagedSourcesByKey[file.key] ?: initialSources[file.key] ?: sourceFor(file)

        val sharedPreps = sortedFiles.associate { it.key to SharedFilePrep() }
        val outcomesByTarget = HashMap<String, Map<String, FileOutcome>>(activeTargets.size)
        val batchStart = System.nanoTime()

        try {
            coroutineScope {
                val ticker = launch {
                    while (isActive) {
                        delay(PROGRESS_INTERVAL_MS)
                        if (progressDirty) publishProgress()
                    }
                }
                try {
                    for ((target, tracker) in trackers) {
                        val cred = target.credential
                        val accountId = cred.accountId
                        val targetFiles = filesForTarget(target, sortedFiles)
                        runningTargetId = accountId
                        _activeTargetFlow.value = cred.email
                        publishProgress()

                        val targetRes = runTarget(
                            target = target,
                            targetFiles = targetFiles,
                            tracker = tracker,
                            multiTarget = multiTarget,
                            sourceProvider = ::resolveSourceForTarget,
                            preStagedErrors = singlePassStageErrors,
                            sharedPreps = sharedPreps,
                        )
                        _targetResults.add(targetRes.summary)
                        outcomesByTarget[accountId] = targetRes.outcomesByKey
                        val tSnap = tracker.files
                        finishedTargetSummaries[accountId] = TargetUploadSummary(
                            accountId = accountId,
                            email = cred.email,
                            totalFiles = targetFiles.size,
                            uploaded = targetRes.summary.uploaded,
                            skipped = targetRes.summary.skipped,
                            rejected = targetRes.rejected,
                            failed = targetRes.summary.failed,
                            cancelled = tSnap.values.count { it.status == UploadStatus.CANCELLED },
                            isRunning = false,
                            isPending = false,
                            error = targetRes.summary.error,
                        )
                        synchronized(_results) { _results.addAll(targetRes.summary.results) }
                        emitProgress()
                    }
                } finally {
                    ticker.cancel()
                    runningTargetId = null
                    _activeTargetFlow.value = null
                }
            }

            // Deferred delete-after-upload (multi-target runs and/or batch camera deleter):
            // gate every candidate through the pure DeletePolicy before deleting.
            val deferredDelete = multiTarget || batchDeleter != null
            if (deleteAfter && deferredDelete && !cancelled) {
                val eligible = mutableListOf<Pair<DjiFile, MediaSource>>()
                for (file in sortedFiles) {
                    val expectingTargets = activeTargets.filter { it.fileKeys == null || file.key in it.fileKeys }
                    if (expectingTargets.isEmpty()) continue
                    val outcomes = expectingTargets.mapNotNull { t -> outcomesByTarget[t.credential.accountId]?.get(file.key) }
                    val source = resolveSourceForTarget(file)
                    val evidence = buildBatchDeleteEvidence(expectingTargets.size, outcomes, source)
                    when (val decision = DeletePolicy.evaluate(evidence)) {
                        DeleteDecision.Allow -> eligible += file to source
                        is DeleteDecision.Keep -> {
                            if (evidence.status == UploadStatus.COMPLETED || evidence.status == UploadStatus.SKIPPED) {
                                recordDeleteKept(file, multiTarget, trackers, decision.reason)
                            }
                        }
                    }
                }

                if (eligible.isNotEmpty()) {
                    val deleter = batchDeleter
                    if (deleter != null) {
                        val errors = runCatching { deleter(eligible.map { it.first }) }
                            .getOrElse { e ->
                                val msg = e.message ?: "Delete failed"
                                eligible.associate { (f, _) -> f.key to msg }
                            }
                        for ((file, source) in eligible) {
                            val err = if (errors.containsKey(file.key)) errors[file.key] else "Delete result missing"
                            applyDeleteOutcome(file, source, multiTarget, trackers, err)
                        }
                    } else {
                        for ((file, source) in eligible) {
                            val err = source.delete()
                            applyDeleteOutcome(file, source, multiTarget, trackers, err)
                        }
                    }
                }
            }
        } finally {
            stagedFilesToClean.forEach { runCatching { it.delete() } }
        }

        publishProgress()
        Log.i(
            Perf.TAG,
            "batch ${sortedFiles.size} files across ${activeTargets.size} target(s): " +
                "${(System.nanoTime() - batchStart) / 1_000_000}ms total; ${perf.summary()}",
        )
        _events.value = UploadEvent.UploadDone
    }

    private fun buildBatchDeleteEvidence(
        expectedTargetCount: Int,
        outcomes: List<FileOutcome>,
        source: MediaSource,
    ): DeleteEvidence {
        val status = when {
            outcomes.any { it.status == UploadStatus.ERROR } -> UploadStatus.ERROR
            outcomes.any { it.status == UploadStatus.CANCELLED } -> UploadStatus.CANCELLED
            outcomes.any { it.status == UploadStatus.REJECTED } -> UploadStatus.REJECTED
            outcomes.size < expectedTargetCount -> UploadStatus.CANCELLED
            outcomes.any { it.status == UploadStatus.COMPLETED } -> UploadStatus.COMPLETED
            outcomes.any { it.status == UploadStatus.SKIPPED } -> UploadStatus.SKIPPED
            else -> UploadStatus.PENDING
        }
        val allConfirmed = outcomes.size == expectedTargetCount && outcomes.all { it.confirmedExact }
        return DeleteEvidence(
            status = status,
            uploadedAndCommitted = outcomes.any { it.uploadedAndCommitted },
            exactSha1Matched = outcomes.any { it.exactSha1Matched },
            matchedByHistoryOnly = outcomes.any { it.matchedByHistoryOnly },
            allTargetsConfirmedExact = allConfirmed,
            mayHaveLostLocation = source.mayHaveLostLocation,
            knownStrippedGps = source.knownStrippedGps,
            originalHidden = source.originalHidden,
            hasLocationPermission = OriginalMedia.hasLocationPermission(context),
        )
    }

    private fun recordDeleteKept(
        file: DjiFile,
        multiTarget: Boolean,
        trackers: List<Pair<UploadTarget, ProgressTracker>>,
        reason: String,
    ) {
        if (multiTarget) {
            val done = trackers.firstNotNullOfOrNull { (_, t) -> t.files[file.key]?.message?.takeIf { it.isNotEmpty() } } ?: "Uploaded"
            deletedAggregateInfo[file.key] = false to "$done • original kept: $reason"
        } else {
            val fp = trackers.firstOrNull()?.second?.files?.get(file.key) ?: return
            val done = fp.message.ifEmpty { "Uploaded" }
            fp.message = "$done • original kept: $reason"
        }
    }

    private fun applyDeleteOutcome(
        file: DjiFile,
        source: MediaSource,
        multiTarget: Boolean,
        trackers: List<Pair<UploadTarget, ProgressTracker>>,
        err: String?,
    ) {
        val where = if (file.cameraPath != null || source.key.startsWith("camera:")) "camera" else "phone"
        if (multiTarget) {
            val done = trackers.firstNotNullOfOrNull { (_, t) -> t.files[file.key]?.message?.takeIf { it.isNotEmpty() } } ?: "Uploaded"
            if (err == null) {
                progress.incDeleted()
                deletedAggregateInfo[file.key] = true to "$done • deleted from $where"
                evictThumb(file, source)
            } else {
                Log.w("UploadManager", "delete-after failed: $err")
                deletedAggregateInfo[file.key] = false to "$done • original kept: $err"
            }
        } else {
            val tracker = trackers.firstOrNull()?.second ?: progress
            val fp = tracker.files[file.key] ?: return
            val done = fp.message.ifEmpty { "Uploaded" }
            if (err == null) {
                fp.deleted = true
                tracker.incDeleted()
                if (tracker !== progress) progress.incDeleted()
                fp.message = "$done • deleted from $where"
                evictThumb(file, source)
            } else {
                Log.w("UploadManager", "delete-after failed: $err")
                fp.message = "$done • original kept: $err"
            }
        }
    }

    private fun evictThumb(file: DjiFile?, source: MediaSource) {
        (context.applicationContext as? com.gpic.android.GpicApp)?.imageLoader?.let { loader ->
            com.gpic.android.data.thumb.evict(
                loader,
                source.key,
                source.lastModifiedMs,
                source.thumbUri,
                file?.cameraThumbPath,
                file?.cameraStorage ?: 0,
            )
        }
    }

    private data class TargetRunOutput(
        val summary: TargetUploadResult,
        val outcomesByKey: Map<String, FileOutcome>,
        val rejected: Int,
    )

    private suspend fun runTarget(
        target: UploadTarget,
        targetFiles: List<DjiFile>,
        tracker: ProgressTracker,
        multiTarget: Boolean,
        sourceProvider: (DjiFile) -> MediaSource,
        preStagedErrors: Map<String, String>,
        sharedPreps: Map<String, SharedFilePrep>,
    ): TargetRunOutput {
        val cred = target.credential
        val accountId = cred.accountId
        val targetResultsList = mutableListOf<UploadResult>()
        val outcomesByKey = HashMap<String, FileOutcome>(targetFiles.size)
        var targetError: String? = null

        if (cancelled) {
            for (file in targetFiles) {
                val fp = tracker.get(file.key)
                val res = cancelledResult(file.key, file.displayName, fp, tracker)
                targetResultsList += res
                outcomesByKey[file.key] = FileOutcome(res, status = UploadStatus.CANCELLED, confirmedExact = false)
                _events.value = UploadEvent.FileResult(res)
            }
            emitProgress()
            return TargetRunOutput(
                summary = TargetUploadResult(
                    accountId = accountId,
                    email = cred.email,
                    results = targetResultsList,
                    uploaded = 0,
                    skipped = 0,
                    failed = 0,
                    error = "Cancelled",
                ),
                outcomesByKey = outcomesByKey,
                rejected = 0,
            )
        }

        val cache = UploadCache(accountState.uploadCacheFile(accountId), accountId)
        val history = UploadHistory(accountState.historyFile(accountId), accountId)
        val checked = CheckedCache(accountState.checkedFile(accountId), accountId)
        val mediaIndex = MediaIndex.forAccount(context, accountId)

        val api = try {
            apiFactory(cred)
        } catch (e: Exception) {
            val msg = e.message ?: "Auth setup failed"
            targetError = msg
            for (file in targetFiles) {
                val fp = tracker.get(file.key)
                fp.status = UploadStatus.ERROR
                fp.message = msg
                fp.error = msg
                tracker.incFailed()
                if (multiTarget) progress.incFailed()
                val res = UploadResult(file.key, file.displayName, false, error = msg)
                targetResultsList += res
                outcomesByKey[file.key] = FileOutcome(res, status = UploadStatus.ERROR, confirmedExact = false)
                _events.value = UploadEvent.FileResult(res)
            }
            emitProgress()
            return TargetRunOutput(
                summary = TargetUploadResult(
                    accountId = accountId,
                    email = cred.email,
                    results = targetResultsList,
                    uploaded = 0,
                    skipped = 0,
                    failed = targetFiles.size,
                    error = targetError,
                ),
                outcomesByKey = outcomesByKey,
                rejected = 0,
            )
        }
        activeApi = api

        val sources = targetFiles.map(sourceProvider)
        val requested = if (threads <= 0) autoThreads(sources.map { it.sizeBytes }) else threads
        val cap = sources.mapNotNull { it.maxParallel }.minOrNull()
        val effectiveThreads = if (cap != null) minOf(requested, cap) else requested
        Log.i("UploadManager", "Starting ${sources.size} files for ${cred.email} with $effectiveThreads threads force=$force")

        val uploadSlots = Semaphore(effectiveThreads)
        val smallSlots = Semaphore(cap?.let { minOf(it, SMALL_PARALLEL) } ?: maxOf(effectiveThreads, SMALL_PARALLEL))
        val checkSlots = Semaphore(maxOf(effectiveThreads, cap?.let { minOf(it, CHECK_PARALLEL) } ?: CHECK_PARALLEL))

        try {
            coroutineScope {
                val hashBatcher = Batcher<ByteArray, String>(this, maxSize = HASH_BATCH, maxWaitMs = 250) { hashes ->
                    val found = api.findMediaByHashes(hashes.distinctBy { GooglePhotosApi.hex(it) })
                    hashes.map { Result.success(found[GooglePhotosApi.hex(it)] ?: "") }
                }
                val commitBatcher = Batcher<GooglePhotosApi.CommitItem, String>(this, maxSize = COMMIT_BATCH, maxWaitMs = 300) { items ->
                    val keys = try {
                        api.commitUploads(items)
                    } catch (e: Exception) {
                        if (items.size == 1) throw e
                        Log.w("UploadManager", "batch commit of ${items.size} failed (${e.message}); committing singly")
                        return@Batcher items.map { runCatching { api.commitUpload(it.token, it.fileName, it.sha1Hash, it.timestamp) } }
                    }
                    keys.map { k -> if (k != null) Result.success(k) else Result.failure(com.gpic.android.data.api.RejectedByPhotosException()) }
                }

                sources.map { source ->
                    async {
                        try {
                            val preErr = preStagedErrors[source.key]
                            val outcome = if (preErr != null) {
                                val fp = tracker.get(source.key)
                                fp.status = UploadStatus.ERROR
                                fp.message = preErr
                                fp.error = preErr
                                tracker.incFailed()
                                if (multiTarget) progress.incFailed()
                                FileOutcome(UploadResult(source.key, source.displayName, false, error = preErr), confirmedExact = false)
                            } else {
                                uploadOne(
                                    source = source,
                                    cred = cred,
                                    api = api,
                                    tracker = tracker,
                                    multiTarget = multiTarget,
                                    cache = cache,
                                    history = history,
                                    checked = checked,
                                    mediaIndex = mediaIndex,
                                    hashBatcher = hashBatcher,
                                    commitBatcher = commitBatcher,
                                    prep = sharedPreps[source.key] ?: SharedFilePrep(),
                                    checkSlots = checkSlots,
                                    uploadSlots = if (source.sizeBytes < SMALL_FILE_BYTES) smallSlots else uploadSlots,
                                )
                            }
                            if (outcome != null) {
                                synchronized(targetResultsList) {
                                    targetResultsList += outcome.result
                                    outcomesByKey[source.key] = outcome
                                }
                                _events.value = UploadEvent.FileResult(outcome.result)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e("UploadManager", "job failed ${e.message}")
                        } finally {
                            emitProgress()
                        }
                    }
                }.forEach { d ->
                    try {
                        d.await()
                    } catch (_: CancellationException) {
                    } catch (e: Exception) {
                        Log.e("UploadManager", "job failed ${e.message}")
                    }
                }

                hashBatcher.close()
                commitBatcher.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            targetError = e.message ?: "Upload failed"
            Log.e("UploadManager", "Target ${cred.email} failed: $targetError", e)
        } finally {
            activeApi = null
            perf.time("indexFlush") { mediaIndex.flush() }
            perf.time("historyWrite") { history.flush(); checked.flush() }
        }

        // Ensure every file in targetFiles has a result entry (e.g. cancelled before worker ran).
        val recordedKeys = targetResultsList.mapTo(HashSet()) { it.filePath }
        for (file in targetFiles) {
            if (file.key !in recordedKeys) {
                val fp = tracker.get(file.key)
                if (fp.status != UploadStatus.CANCELLED && fp.status != UploadStatus.ERROR) {
                    fp.status = UploadStatus.CANCELLED
                    fp.message = "Cancelled"
                }
                val err = fp.error ?: if (fp.status == UploadStatus.CANCELLED) "Cancelled" else "Failed"
                val res = UploadResult(file.key, file.displayName, false, error = err)
                targetResultsList += res
                outcomesByKey[file.key] = FileOutcome(res, status = fp.status, confirmedExact = false)
            }
        }

        val failedCount = tracker.failed
        val cancelledCount = tracker.files.values.count { it.status == UploadStatus.CANCELLED }
        if (targetError == null && failedCount > 0) {
            targetError = targetResultsList.firstOrNull { !it.success && !it.rejected && it.error.isNotBlank() && it.error != "Cancelled" }?.error
        } else if (targetError == null && cancelledCount > 0) {
            targetError = "Cancelled"
        }

        return TargetRunOutput(
            summary = TargetUploadResult(
                accountId = accountId,
                email = cred.email,
                results = targetResultsList,
                uploaded = tracker.completed,
                skipped = tracker.skipped,
                failed = failedCount,
                error = targetError,
            ),
            outcomesByKey = outcomesByKey,
            rejected = tracker.rejected,
        )
    }

    private fun authService(cred: Credential): String {
        return try {
            cred.authString.split("&").firstOrNull { it.startsWith("service=") }?.substringAfter("=")
                ?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: "(none)"
        } catch (_: Exception) {
            "(unknown)"
        }
    }

    private fun hint403(cred: Credential, base: String?, phase: String): String {
        val b = base ?: "Failed"
        if (!b.contains("403")) return b
        val svc = authService(cred)
        val extra = if (svc.contains("userinfo")) " You pasted the WRONG logcat line (Google login, not Photos). Filter logcat by photos.native."
        else if (!svc.contains("photos")) " Service does not look like Photos internal API." else ""
        return b + " | 403 Forbidden at " + phase + " (service=" + svc + ")." + extra +
            " Bearer OK but scope denied: adb logcat | grep photos.native, reopen Photos, copy FULL androidId=...&service=... line, retry."
    }

    /** Remember what's in the library for album suggestions. Before any delete: it reads the file. */
    private fun index(source: MediaSource, mediaKey: String, mediaIndex: MediaIndex) {
        if (mediaKey.isEmpty()) return
        perf.time("index") {
            runCatching {
                val c = source.captureInfo()
                mediaIndex.record(IndexedMedia(mediaKey, source.displayName, c.takenMs, c.lat, c.lon, source.thumbUri))
            }.onFailure { Log.w("UploadManager", "index failed for ${source.displayName}: ${it.message}") }
        }
    }

    private fun skipped(
        source: MediaSource,
        fp: FileProgress,
        tracker: ProgressTracker,
        multiTarget: Boolean,
        mediaKey: String,
        why: String,
        checked: CheckedCache,
        mediaIndex: MediaIndex,
    ): FileOutcome {
        if (why != CHECKED_BEFORE) index(source, mediaKey, mediaIndex)
        if (why == ALREADY_IN_LIBRARY) remember(source, mediaKey, checked)
        fp.status = UploadStatus.SKIPPED
        fp.message = why
        tracker.incSkipped()
        if (multiTarget) progress.incSkipped()
        val exactMatch = why == ALREADY_IN_LIBRARY
        val historyOnly = !exactMatch
        // Single-target without a batch deleter deletes immediately; multi-target and batch-deleter defer until all targets confirm.
        if (deleteAfter && !multiTarget && batchDeleter == null) {
            val evidence = DeleteEvidence(
                status = UploadStatus.SKIPPED,
                uploadedAndCommitted = false,
                exactSha1Matched = exactMatch,
                matchedByHistoryOnly = historyOnly,
                allTargetsConfirmedExact = exactMatch,
                mayHaveLostLocation = source.mayHaveLostLocation,
                knownStrippedGps = source.knownStrippedGps,
                originalHidden = source.originalHidden,
                hasLocationPermission = OriginalMedia.hasLocationPermission(context),
            )
            deleteOriginal(source, fp, tracker, evidence)
        }
        emitProgress()
        return FileOutcome(
            result = UploadResult(source.key, source.displayName, true, mediaKey, skipped = true),
            status = UploadStatus.SKIPPED,
            confirmedExact = exactMatch,
            exactSha1Matched = exactMatch,
            matchedByHistoryOnly = historyOnly,
        )
    }

    /**
     * Remember a confirmed file so a re-run skips it. Not one read without its location: once the permission
     * is granted, the next run must read the original and upload it with GPS.
     */
    private fun remember(source: MediaSource, mediaKey: String, checked: CheckedCache) {
        if (!source.mayHaveLostLocation) checked.record(source.key, source.sizeBytes, source.lastModifiedMs, mediaKey)
    }

    private fun deleteOriginal(source: MediaSource, fp: FileProgress, tracker: ProgressTracker, evidence: DeleteEvidence) {
        val done = fp.message.ifEmpty { "Uploaded" }
        when (val decision = DeletePolicy.evaluate(evidence)) {
            is DeleteDecision.Keep -> {
                fp.message = "$done • original kept: ${decision.reason}"
                return
            }
            DeleteDecision.Allow -> Unit
        }
        val err = source.delete()
        val where = if (source.key.startsWith("camera:")) "camera" else "phone"
        if (err == null) {
            fp.deleted = true
            tracker.incDeleted()
            if (tracker !== progress) progress.incDeleted()
            fp.message = "$done • deleted from $where"
            evictThumb(null, source)
            return
        }
        Log.w("UploadManager", "delete-after failed: $err")
        fp.message = "$done • original kept: $err"
    }

    private data class FileOutcome(
        val result: UploadResult,
        val status: UploadStatus = when {
            result.success -> UploadStatus.COMPLETED
            result.rejected -> UploadStatus.REJECTED
            result.error == "Cancelled" -> UploadStatus.CANCELLED
            else -> UploadStatus.ERROR
        },
        val confirmedExact: Boolean = false,
        val uploadedAndCommitted: Boolean = false,
        val exactSha1Matched: Boolean = false,
        val matchedByHistoryOnly: Boolean = false,
    )

    private suspend fun uploadOne(
        source: MediaSource,
        cred: Credential,
        api: GooglePhotosApi,
        tracker: ProgressTracker,
        multiTarget: Boolean,
        cache: UploadCache,
        history: UploadHistory,
        checked: CheckedCache,
        mediaIndex: MediaIndex,
        hashBatcher: Batcher<ByteArray, String>,
        commitBatcher: Batcher<GooglePhotosApi.CommitItem, String>,
        prep: SharedFilePrep,
        checkSlots: Semaphore,
        uploadSlots: Semaphore,
    ): FileOutcome? {
        checkSlots.acquire()
        var checking = true
        fun endCheck() {
            if (checking) {
                checking = false
                checkSlots.release()
            }
        }
        try {
            if (cancelled) {
                val fp = tracker.get(source.key)
                return FileOutcome(cancelledResult(source.key, source.displayName, fp, tracker), confirmedExact = false)
            }
            return uploadOneChecked(
                source = source,
                cred = cred,
                api = api,
                tracker = tracker,
                multiTarget = multiTarget,
                cache = cache,
                history = history,
                checked = checked,
                mediaIndex = mediaIndex,
                hashBatcher = hashBatcher,
                commitBatcher = commitBatcher,
                prep = prep,
                endCheck = ::endCheck,
                uploadSlots = uploadSlots,
            )
        } finally {
            endCheck()
        }
    }

    private suspend fun uploadOneChecked(
        source: MediaSource,
        cred: Credential,
        api: GooglePhotosApi,
        tracker: ProgressTracker,
        multiTarget: Boolean,
        cache: UploadCache,
        history: UploadHistory,
        checked: CheckedCache,
        mediaIndex: MediaIndex,
        hashBatcher: Batcher<ByteArray, String>,
        commitBatcher: Batcher<GooglePhotosApi.CommitItem, String>,
        prep: SharedFilePrep,
        endCheck: () -> Unit,
        uploadSlots: Semaphore,
    ): FileOutcome {
        val fp = tracker.get(source.key)
        val size = source.sizeBytes
        var phase = UploadStatus.PREPARING
        fun enter(status: UploadStatus, msg: String) {
            phase = status
            fp.status = status
            fp.message = msg
            emitProgress()
        }

        fp.totalBytes = size
        val remembered = if (force || source.singlePass) null else checked.find(source.key, size, source.lastModifiedMs)
        if (remembered == CheckedCache.REJECTED) {
            return rejected(source, fp, tracker, multiTarget, "Google Photos didn't accept this file on an earlier run, so it isn't sent again")
        }
        if (remembered != null && !deleteAfter) {
            return skipped(source, fp, tracker, multiTarget, remembered, CHECKED_BEFORE, checked, mediaIndex)
        }
        enter(UploadStatus.PREPARING, "Opening file…")
        val withheld = if (source.knownStrippedGps && !source.originalHidden && OriginalMedia.hasLocationPermission(context))
            "Android didn't hand over the original file, so its location would be lost. Retry in a moment." else null
        (withheld ?: perf.time("prepare") { source.checkReadable() })?.let { err ->
            fp.status = UploadStatus.ERROR
            fp.message = err
            fp.error = err
            tracker.incFailed()
            if (multiTarget) progress.incFailed()
            emitProgress()
            return FileOutcome(UploadResult(source.key, source.displayName, false, error = err), confirmedExact = false)
        }
        if (!source.singlePass) {
            val notMedia = prep.getOrComputeSniff {
                runCatching { source.open(0).use { MediaSniff.mismatch(source.displayName, readHead(it, MediaSniff.HEAD_BYTES)) } }.getOrNull()
            }
            if (notMedia != null) {
                checked.recordRejected(source.key, size, source.lastModifiedMs)
                return rejected(source, fp, tracker, multiTarget, notMedia)
            }
        }

        try {
            var sha1: ByteArray? = null
            var staleKey: String? = null
            if (!force && !source.singlePass) {
                val cached = prep.peekSha1()
                sha1 = if (cached != null) {
                    cached
                } else {
                    enter(UploadStatus.HASHING, "Calculating hash…")
                    prep.getOrComputeSha1 {
                        var lastHashEmit = 0L
                        perf.time("hash") {
                            computeSha1WithProgress(source::open, size, { cancelled }) { read, total ->
                                fp.updateBytes((read * 0.1).toLong().coerceAtMost(total), total)
                                val now = System.currentTimeMillis()
                                if (now - lastHashEmit > 300) {
                                    lastHashEmit = now
                                    fp.message = "Hashing ${(read.toFloat() / total * 100).toInt()}%…"
                                    emitProgress()
                                }
                            }
                        }
                    }
                }
                fp.bytesUploaded = 0
                if (cancelled) return FileOutcome(cancelledResult(source.key, source.displayName, fp, tracker), confirmedExact = false)

                Log.i("GPicMedia", "${source.displayName} sha1=${sha1.joinToString("") { "%02x".format(it) }} lostLocation=${source.mayHaveLostLocation}")
                enter(UploadStatus.CHECKING, "Checking if already backed up…")
                val existingKey = perf.time("hashCheck") { hashBatcher.submit(sha1) }
                if (existingKey.isNotEmpty()) {
                    return skipped(source, fp, tracker, multiTarget, existingKey, ALREADY_IN_LIBRARY, checked, mediaIndex)
                }
                source.openRedacted?.let { openPlain ->
                    val plain = prep.getOrComputePlainSha1 {
                        enter(UploadStatus.CHECKING, "Checking for a copy without location…")
                        perf.time("plainRecheck") {
                            computeSha1WithProgress(openPlain, size, { cancelled })
                        }
                    }
                    if (!plain.contentEquals(sha1)) {
                        staleKey = hashBatcher.submit(plain).ifEmpty { null }
                    }
                    Log.i("GPicMedia", "${source.displayName} plain sha1=${plain.joinToString("") { "%02x".format(it) }} staleCopy=${staleKey != null}")
                    if (cancelled) return FileOutcome(cancelledResult(source.key, source.displayName, fp, tracker), confirmedExact = false)
                }
            } else if (!force) {
                history.find(source.displayName, size)?.let {
                    return skipped(source, fp, tracker, multiTarget, it, "Uploaded before from this phone", checked, mediaIndex)
                }
            }
            if (cancelled) return FileOutcome(cancelledResult(source.key, source.displayName, fp, tracker), confirmedExact = false)
            endCheck()
            enter(UploadStatus.QUEUED, "Not backed up yet • waiting for an upload slot")
            val committable = uploadSlots.withPermit {
                if (cancelled) return FileOutcome(cancelledResult(source.key, source.displayName, fp, tracker), confirmedExact = false)

                var uploadId: String? = null
                var resumeOffset = 0L
                var commitToken: gphotos.CommitTokenOuterClass.CommitToken? = null
                cache.get(source.key)?.optString("upload_id", "")?.takeIf { it.isNotEmpty() }?.let { cachedId ->
                    val (nextByte, token) = api.tryResumeSession(cachedId, size)
                    if (token != null) commitToken = token
                    else if (nextByte != null) {
                        uploadId = cachedId
                        resumeOffset = nextByte
                        fp.resumeOffset = nextByte
                        fp.updateBytes(nextByte, size)
                        enter(UploadStatus.RESUMING, "Resuming from ${"%.1f".format(if (size > 0) nextByte * 100f / size else 0f)}%")
                    }
                }

                if (uploadId == null && commitToken == null) {
                    enter(UploadStatus.UPLOADING, "Requesting upload token…")
                    val cachedSha = sha1 ?: if (!source.singlePass) prep.peekSha1() else null
                    uploadId = perf.time("token") {
                        if (cachedSha != null) api.getUploadToken(Base64.getEncoder().encodeToString(cachedSha), size)
                        else api.getUploadTokenSkipHash(size)
                    }
                    perf.time("cacheWrite") { cache.set(source.key, uploadId!!, size) }
                }

                if (commitToken == null) {
                    if (fp.status != UploadStatus.RESUMING) enter(UploadStatus.UPLOADING, "Uploading…") else phase = UploadStatus.RESUMING
                    val hashOut = if (sha1 == null) mutableListOf<ByteArray>() else null
                    commitToken = perf.time("upload") {
                        api.uploadStream(
                            openStream = source::open,
                            fileSize = size,
                            uploadId = uploadId!!,
                            onProgress = { read, total ->
                                if (fp.status == UploadStatus.RESUMING && read >= fp.resumeOffset + 1024 * 1024) {
                                    fp.status = UploadStatus.UPLOADING
                                }
                                if (fp.trackUpload(read, total)) emitProgress()
                            },
                            resumeOffset = resumeOffset,
                            hashOut = hashOut,
                        )
                    }
                    if (sha1 == null) {
                        sha1 = hashOut?.firstOrNull()
                        if (sha1 != null && !source.singlePass) prep.setSha1IfAbsent(sha1!!)
                    }
                    fp.bytesUploaded = size
                }
                if (sha1 == null) {
                    sha1 = if (!source.singlePass) {
                        prep.getOrComputeSha1 {
                            enter(UploadStatus.HASHING, "Hashing for commit…")
                            computeSha1WithProgress(source::open, size, { cancelled })
                        }
                    } else {
                        enter(UploadStatus.HASHING, "Hashing for commit…")
                        computeSha1WithProgress(source::open, size, { cancelled })
                    }
                }
                commitToken!!
            }
            enter(UploadStatus.COMMITTING, "Finalizing…")
            val mediaKey = perf.time("commit") {
                commitBatcher.submit(
                    GooglePhotosApi.CommitItem(
                        committable,
                        source.displayName,
                        sha1!!,
                        source.lastModifiedMs.takeIf { it > 0 }?.div(1000) ?: (System.currentTimeMillis() / 1000),
                    ),
                )
            }
            perf.time("cacheWrite") { cache.remove(source.key) }
            Log.i("GPicMedia", "${source.displayName} committed key=${mediaKey.take(12)}…")
            perf.time("historyWrite") {
                history.record(source.displayName, size, mediaKey)
                remember(source, mediaKey, checked)
            }

            fp.status = UploadStatus.COMPLETED
            fp.message = if (source.knownStrippedGps) "Uploaded without its location: Android hides it from apps in folders with a .nomedia file" else "Uploaded"
            fp.bytesUploaded = size
            tracker.incCompleted()
            if (multiTarget) progress.incCompleted()
            index(source, mediaKey, mediaIndex)
            if (staleKey != null) {
                fp.staleKey = staleKey
                fp.message = "Uploaded with location • the older copy without it is still in Google Photos (delete it there)"
                tracker.incRelocated()
                if (multiTarget) progress.incRelocated()
            }
            if (deleteAfter && !multiTarget && batchDeleter == null) {
                val evidence = DeleteEvidence(
                    status = UploadStatus.COMPLETED,
                    uploadedAndCommitted = true,
                    exactSha1Matched = false,
                    matchedByHistoryOnly = false,
                    allTargetsConfirmedExact = true,
                    mayHaveLostLocation = source.mayHaveLostLocation,
                    knownStrippedGps = source.knownStrippedGps,
                    originalHidden = source.originalHidden,
                    hasLocationPermission = OriginalMedia.hasLocationPermission(context),
                )
                deleteOriginal(source, fp, tracker, evidence)
            }
            emitProgress()
            return FileOutcome(
                result = UploadResult(source.key, source.displayName, true, mediaKey),
                status = UploadStatus.COMPLETED,
                confirmedExact = true,
                uploadedAndCommitted = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.gpic.android.data.api.RejectedByPhotosException) {
            cache.remove(source.key)
            checked.recordRejected(source.key, size, source.lastModifiedMs)
            return rejected(source, fp, tracker, multiTarget, "Google Photos didn't accept this file (it doesn't take WhatsApp stickers, for example). It won't be sent again")
        } catch (e: Exception) {
            if (cancelled) return FileOutcome(cancelledResult(source.key, source.displayName, fp, tracker), status = UploadStatus.CANCELLED, confirmedExact = false)
            fp.status = UploadStatus.ERROR
            fp.message = hint403(cred, e.message, phase.name)
            fp.error = e.message
            tracker.incFailed()
            if (multiTarget) progress.incFailed()
            emitProgress()
            Log.e("UploadManager", "Upload failed ${source.displayName} at $phase: ${e.message}", e)
            return FileOutcome(UploadResult(source.key, source.displayName, false, error = e.message ?: "Failed"), status = UploadStatus.ERROR, confirmedExact = false)
        }
    }

    /** Final, not an error: Retry would only be refused again. The original is never deleted. */
    private fun rejected(
        source: MediaSource,
        fp: FileProgress,
        tracker: ProgressTracker,
        multiTarget: Boolean,
        why: String,
    ): FileOutcome {
        fp.status = UploadStatus.REJECTED
        fp.message = why
        tracker.incRejected()
        if (multiTarget) progress.incRejected()
        emitProgress()
        Log.i("UploadManager", "${source.displayName}: not accepted by Google Photos")
        return FileOutcome(UploadResult(source.key, source.displayName, false, error = why, rejected = true), status = UploadStatus.REJECTED, confirmedExact = false)
    }

    private fun cancelledResult(key: String, displayName: String, fp: FileProgress, @Suppress("UNUSED_PARAMETER") tracker: ProgressTracker): UploadResult {
        fp.status = UploadStatus.CANCELLED
        fp.message = "Cancelled"
        emitProgress()
        return UploadResult(key, displayName, false, error = "Cancelled")
    }
}

private class SharedFilePrep {
    private val sniffMutex = Mutex()
    private var sniffDone = false
    private var sniffMismatch: String? = null

    private val sha1Mutex = Mutex()
    @Volatile private var sha1: ByteArray? = null

    private val plainSha1Mutex = Mutex()
    private var plainSha1Done = false
    private var plainSha1: ByteArray? = null

    suspend fun getOrComputeSniff(compute: suspend () -> String?): String? {
        if (sniffDone) return sniffMismatch
        return sniffMutex.withLock {
            if (!sniffDone) {
                sniffMismatch = compute()
                sniffDone = true
            }
            sniffMismatch
        }
    }

    fun peekSha1(): ByteArray? = sha1

    fun setSha1IfAbsent(digest: ByteArray) {
        if (sha1 == null) sha1 = digest
    }

    suspend fun getOrComputeSha1(compute: suspend () -> ByteArray): ByteArray {
        sha1?.let { return it }
        return sha1Mutex.withLock {
            sha1 ?: compute().also { sha1 = it }
        }
    }

    suspend fun getOrComputePlainSha1(compute: suspend () -> ByteArray): ByteArray {
        if (plainSha1Done) return plainSha1!!
        return plainSha1Mutex.withLock {
            if (!plainSha1Done) {
                plainSha1 = compute()
                plainSha1Done = true
            }
            plainSha1!!
        }
    }
}

private class StagedSinglePassSource(
    private val original: MediaSource,
    private val stagedFile: File,
) : MediaSource {
    override val key get() = original.key
    override val displayName get() = original.displayName
    override val sizeBytes get() = stagedFile.length()
    override val lastModifiedMs get() = original.lastModifiedMs
    override val singlePass get() = false
    override val mayHaveLostLocation get() = original.mayHaveLostLocation
    override val knownStrippedGps get() = original.knownStrippedGps
    override val originalHidden get() = original.originalHidden
    override fun checkReadable(): String? = if (!stagedFile.exists()) "Local file missing: ${original.displayName}" else null
    override fun open(offset: Long): InputStream =
        FileInputStream(stagedFile).apply { if (offset > 0) channel.position(offset) }
    override fun delete(): String? = original.delete()
    override fun captureInfo(): CaptureInfo = original.captureInfo()
    override val thumbUri: String? get() = original.thumbUri
}

private fun normalizeTargets(targets: List<UploadTarget>): List<UploadTarget> {
    if (targets.size <= 1) return targets
    val byId = LinkedHashMap<String, UploadTarget>(targets.size)
    for (t in targets) {
        val id = t.credential.accountId
        val existing = byId[id]
        byId[id] = when {
            existing == null -> t
            existing.fileKeys == null || t.fileKeys == null -> UploadTarget(existing.credential, null)
            else -> UploadTarget(existing.credential, existing.fileKeys + t.fileKeys)
        }
    }
    return byId.values.toList()
}

private fun filesForTarget(target: UploadTarget, sortedFiles: List<DjiFile>): List<DjiFile> =
    target.fileKeys?.let { keys -> sortedFiles.filter { it.key in keys } } ?: sortedFiles

private fun sanitizeFilename(name: String): String =
    name.replace(Regex("""[^A-Za-z0-9._-]"""), "_").take(80).ifEmpty { "media.bin" }

private fun computeSha1WithProgress(
    openStream: (offset: Long) -> InputStream,
    fileSize: Long,
    isCancelled: () -> Boolean,
    onProgress: ((bytesRead: Long, total: Long) -> Unit)? = null,
): ByteArray {
    val md = MessageDigest.getInstance("SHA-1")
    openStream(0).use { s ->
        val buf = ByteArray(1024 * 1024)
        var total = 0L
        while (true) {
            if (isCancelled()) throw RuntimeException("Upload cancelled")
            val r = s.read(buf)
            if (r == -1) break
            md.update(buf, 0, r)
            total += r
            onProgress?.invoke(total, fileSize)
        }
    }
    return md.digest()
}

private fun trackerSummary(
    target: UploadTarget,
    tracker: ProgressTracker,
    isRunning: Boolean,
    isPending: Boolean,
): TargetUploadSummary = TargetUploadSummary(
    accountId = target.credential.accountId,
    email = target.credential.email,
    totalFiles = tracker.totalFiles,
    uploaded = tracker.completed,
    skipped = tracker.skipped,
    rejected = tracker.rejected,
    failed = tracker.failed,
    cancelled = tracker.files.values.count { it.status == UploadStatus.CANCELLED },
    isRunning = isRunning,
    isPending = isPending,
)

private fun aggregateFileProgress(
    file: DjiFile,
    perTarget: List<FileProgress>,
    deletedInfo: Pair<Boolean, String>?,
): FileProgress {
    val activeStatuses = setOf(
        UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.DOWNLOADING,
        UploadStatus.COMMITTING, UploadStatus.CHECKING, UploadStatus.HASHING, UploadStatus.PREPARING,
    )
    val active = perTarget.firstOrNull { it.status in activeStatuses }
    if (active != null) return active
    val err = perTarget.firstOrNull { it.status == UploadStatus.ERROR }
    if (err != null) return err
    val canc = perTarget.firstOrNull { it.status == UploadStatus.CANCELLED }
    if (canc != null) return canc
    val queued = perTarget.firstOrNull { it.status == UploadStatus.QUEUED || it.status == UploadStatus.PENDING }
    if (queued != null) return queued
    val chosen = perTarget.firstOrNull { it.status == UploadStatus.COMPLETED }
        ?: perTarget.firstOrNull { it.status == UploadStatus.REJECTED }
        ?: perTarget.firstOrNull { it.status == UploadStatus.SKIPPED }
        ?: perTarget.first()
    if (deletedInfo != null) {
        return chosen.copy(deleted = deletedInfo.first, message = deletedInfo.second)
    }
    return chosen
}

private const val ALREADY_IN_LIBRARY = "Already in library"
private const val CHECKED_BEFORE = "Already in library (checked on an earlier run)"
private const val PROGRESS_INTERVAL_MS = 250L
private const val CHECK_PARALLEL = 32
/** Hashes per duplicate-check request (100 took ~0.6 s) and uploads per commit request (20 took ~1.1 s). */
private const val HASH_BATCH = GooglePhotosApi.HASH_BATCH
private const val COMMIT_BATCH = GooglePhotosApi.COMMIT_BATCH
private const val SMALL_PARALLEL = 24
private const val SMALL_FILE_BYTES = 2L * 1024 * 1024
