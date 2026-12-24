import java.io.IOException;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class FileIoBenchmark {
    private static final int RANDOM_OPS = 10_000;
    private static final long RANDOM_READ_SEED = 987654321L;
    private static final long RANDOM_UPDATE_SEED = 123456789L;

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = parseArgs(args);
        String mode = opts.getOrDefault("mode", "verify");
        Path dir = Path.of(opts.getOrDefault("dir", "target/file-io-run"));
        Files.createDirectories(dir);

        switch (mode) {
            case "verify" -> runVerify(dir, Path.of(opts.getOrDefault("evidence", "file-io/evidence")));
            case "bench" -> runBench(
                    createStorage(opts.get("method")),
                    Integer.parseInt(opts.getOrDefault("count", "10000")),
                    Integer.parseInt(opts.getOrDefault("warmup", "3")),
                    Integer.parseInt(opts.getOrDefault("runs", "7")),
                    dir
            );
            case "ram-probe" -> runRamProbe(
                    createStorage(opts.get("method")),
                    Integer.parseInt(opts.getOrDefault("count", "1000000")),
                    dir
            );
            default -> throw new IllegalArgumentException("Unknown mode: " + mode);
        }
    }

    private static FileIoStorage createStorage(String method) {
        if (method == null) {
            throw new IllegalArgumentException("--method is required (raf|channel|mmap)");
        }
        return switch (method) {
            case "raf" -> new RandomAccessFileStorage();
            case "channel" -> new FileChannelStorage();
            case "mmap" -> new MappedFileStorage();
            default -> throw new IllegalArgumentException("Unknown method: " + method);
        };
    }

    private static void runVerify(Path workDir, Path evidenceDir) throws Exception {
        Files.createDirectories(evidenceDir);

        int verifyCount = 10_000;
        List<CurrencyQuote> quotes = CurrencyQuote.generateDataset(verifyCount, CurrencyQuote.DEFAULT_SEED);

        // Save 10-row CSV sample of canonical dataset
        StringBuilder csv = new StringBuilder();
        csv.append("id,timestamp_ms,pair,bid,ask,volume,flags,checksum,sequence_tag\n");
        for (int i = 0; i < 10; i++) {
            csv.append(quotes.get(i).toCsvRow()).append('\n');
        }
        Files.writeString(evidenceDir.resolve("sample-quotes.csv"), csv.toString());

        List<FileIoStorage> storages = List.of(
                new RandomAccessFileStorage(),
                new FileChannelStorage(),
                new MappedFileStorage()
        );

        Map<String, String> seqHashes = new HashMap<>();
        Map<String, String> updHashes = new HashMap<>();

        int[] updateIndices = CurrencyQuote.generateRandomIndices(verifyCount, 1000, RANDOM_UPDATE_SEED);
        updateIndices[0] = 4242; // deterministic target record for explicit offset demonstration

        CurrencyQuote beforeOffsetWrite = null;
        CurrencyQuote afterOffsetWrite = null;

        for (FileIoStorage storage : storages) {
            Path file = workDir.resolve("verify-" + storage.id() + ".bin");
            storage.writeSequential(file, quotes, true);
            long expectedBytes = (long) verifyCount * CurrencyQuote.RECORD_SIZE;
            long actualBytes = Files.size(file);
            if (actualBytes != expectedBytes) {
                throw new IllegalStateException("File size mismatch for " + storage.id() + ": " + actualBytes);
            }
            seqHashes.put(storage.id(), sha256(file));

            FileIoStorage.ReadResult seqRead = storage.readSequential(file, verifyCount);
            if (seqRead.recordsRead() != verifyCount) {
                throw new IllegalStateException("Read count mismatch for " + storage.id());
            }

            if (storage.id().equals("raf")) {
                beforeOffsetWrite = storage.readAt(file, 4242);
            }

            storage.updateRandomByOffset(file, updateIndices, 0.2500, true);
            updHashes.put(storage.id(), sha256(file));

            if (storage.id().equals("raf")) {
                afterOffsetWrite = storage.readAt(file, 4242);
            }
        }

        if (seqHashes.values().stream().distinct().count() != 1) {
            throw new IllegalStateException("Sequential write SHA-256 mismatch: " + seqHashes);
        }
        if (updHashes.values().stream().distinct().count() != 1) {
            throw new IllegalStateException("Random offset update SHA-256 mismatch: " + updHashes);
        }
        if (beforeOffsetWrite == null || afterOffsetWrite == null || !afterOffsetWrite.isChecksumValid()) {
            throw new IllegalStateException("Offset update verification failed");
        }

        String verifyJson = String.format(
                Locale.ROOT,
                """
                {
                  "record_size_bytes": %d,
                  "seed": %d,
                  "verify_count": %d,
                  "sequential_sha256": "%s",
                  "after_random_update_sha256": "%s",
                  "all_methods_byte_identical": true,
                  "offset_demo": {
                    "record_index": 4242,
                    "byte_offset": %d,
                    "before": {
                      "pair": "%s",
                      "bid": %.4f,
                      "ask": %.4f,
                      "flags": %d,
                      "sequence_tag": %d,
                      "checksum": %d
                    },
                    "after": {
                      "pair": "%s",
                      "bid": %.4f,
                      "ask": %.4f,
                      "flags": %d,
                      "sequence_tag": %d,
                      "checksum": %d
                    }
                  }
                }
                """,
                CurrencyQuote.RECORD_SIZE,
                CurrencyQuote.DEFAULT_SEED,
                verifyCount,
                seqHashes.get("raf"),
                updHashes.get("raf"),
                4242L * CurrencyQuote.RECORD_SIZE,
                beforeOffsetWrite.pair().trim(), beforeOffsetWrite.bid(), beforeOffsetWrite.ask(),
                beforeOffsetWrite.flags(), beforeOffsetWrite.sequenceTag(), beforeOffsetWrite.checksum(),
                afterOffsetWrite.pair().trim(), afterOffsetWrite.bid(), afterOffsetWrite.ask(),
                afterOffsetWrite.flags(), afterOffsetWrite.sequenceTag(), afterOffsetWrite.checksum()
        );
        Files.writeString(evidenceDir.resolve("verify.json"), verifyJson);
        System.out.println("VERIFY OK: sha256=" + seqHashes.get("raf") + " updated_sha256=" + updHashes.get("raf"));
    }

    private static void runBench(FileIoStorage storage, int count, int warmup, int runs, Path dir) throws Exception {
        List<CurrencyQuote> quotes = CurrencyQuote.generateDataset(count, CurrencyQuote.DEFAULT_SEED);
        int[] readIndices = CurrencyQuote.generateRandomIndices(count, RANDOM_OPS, RANDOM_READ_SEED);
        int[] updateIndices = CurrencyQuote.generateRandomIndices(count, RANDOM_OPS, RANDOM_UPDATE_SEED);
        Path file = dir.resolve("bench-" + storage.id() + "-" + count + ".bin");

        // Warmup
        for (int i = 0; i < warmup; i++) {
            storage.writeSequential(file, quotes, false);
            storage.readSequential(file, count);
            storage.readRandom(file, readIndices);
            storage.updateRandomByOffset(file, updateIndices, 0.05, false);
            storage.writeSequential(file, quotes, true);
        }

        System.gc();
        Thread.sleep(50);

        double[] writeNoSyncMs = new double[runs];
        double[] writeSyncWriteMs = new double[runs];
        double[] writeSyncFsyncMs = new double[runs];
        double[] writeSyncTotalMs = new double[runs];
        double[] readSeqMs = new double[runs];
        double[] readRandMs = new double[runs];
        double[] updateRandNoSyncMs = new double[runs];
        double[] updateRandSyncMs = new double[runs];

        MemoryTracker tracker = new MemoryTracker();
        tracker.sample();

        long expectedSeqDigest = 0L;
        long expectedRandDigest = 0L;

        for (int i = 0; i < runs; i++) {
            FileIoStorage.WriteResult wNoSync = storage.writeSequential(file, quotes, false);
            writeNoSyncMs[i] = toMs(wNoSync.totalNanos());
            tracker.sample();

            FileIoStorage.WriteResult wSync = storage.writeSequential(file, quotes, true);
            writeSyncWriteMs[i] = toMs(wSync.writeNanos());
            writeSyncFsyncMs[i] = toMs(wSync.syncNanos());
            writeSyncTotalMs[i] = toMs(wSync.totalNanos());
            tracker.sample();

            FileIoStorage.ReadResult rSeq = storage.readSequential(file, count);
            readSeqMs[i] = toMs(rSeq.elapsedNanos());
            if (i == 0) expectedSeqDigest = rSeq.digestSum();
            else if (rSeq.digestSum() != expectedSeqDigest) throw new IllegalStateException("Seq digest mismatch");
            tracker.sample();

            FileIoStorage.ReadResult rRand = storage.readRandom(file, readIndices);
            readRandMs[i] = toMs(rRand.elapsedNanos());
            if (i == 0) expectedRandDigest = rRand.digestSum();
            else if (rRand.digestSum() != expectedRandDigest) throw new IllegalStateException("Rand digest mismatch");
            tracker.sample();

            FileIoStorage.WriteResult uNoSync = storage.updateRandomByOffset(file, updateIndices, 0.05, false);
            updateRandNoSyncMs[i] = toMs(uNoSync.totalNanos());
            tracker.sample();

            // Restore clean file before sync update test
            storage.writeSequential(file, quotes, false);
            FileIoStorage.WriteResult uSync = storage.updateRandomByOffset(file, updateIndices, 0.05, true);
            updateRandSyncMs[i] = toMs(uSync.totalNanos());
            tracker.sample();
        }

        // Emit single JSON line to stdout
        System.out.printf(
                Locale.ROOT,
                "{\"method\":\"%s\",\"count\":%d,\"file_bytes\":%d,\"runs\":%d," +
                        "\"write_nosync_p50_ms\":%.3f,\"write_nosync_mean_ms\":%.3f," +
                        "\"write_sync_write_p50_ms\":%.3f,\"write_sync_fsync_p50_ms\":%.3f,\"write_sync_total_p50_ms\":%.3f,\"write_sync_total_mean_ms\":%.3f," +
                        "\"read_seq_p50_ms\":%.3f,\"read_seq_mean_ms\":%.3f," +
                        "\"read_rand_p50_ms\":%.3f,\"read_rand_mean_ms\":%.3f," +
                        "\"update_rand_nosync_p50_ms\":%.3f,\"update_rand_sync_p50_ms\":%.3f," +
                        "\"peak_heap_used_mb\":%.2f,\"peak_runtime_total_mb\":%.2f," +
                        "\"peak_direct_kb\":%.1f,\"peak_mapped_kb\":%.1f," +
                        "\"peak_vm_rss_kb\":%d,\"peak_vm_hwm_kb\":%d,\"peak_rss_file_kb\":%d,\"peak_rss_anon_kb\":%d}%n",
                storage.id(),
                count,
                (long) count * CurrencyQuote.RECORD_SIZE,
                runs,
                median(writeNoSyncMs), mean(writeNoSyncMs),
                median(writeSyncWriteMs), median(writeSyncFsyncMs), median(writeSyncTotalMs), mean(writeSyncTotalMs),
                median(readSeqMs), mean(readSeqMs),
                median(readRandMs), mean(readRandMs),
                median(updateRandNoSyncMs), median(updateRandSyncMs),
                tracker.peakHeapUsedMb, tracker.peakRuntimeTotalMb,
                tracker.peakDirectKb, tracker.peakMappedKb,
                tracker.peakVmRssKb, tracker.peakVmHwmKb, tracker.peakRssFileKb, tracker.peakRssAnonKb
        );
    }

    private static void runRamProbe(FileIoStorage storage, int count, Path dir) throws Exception {
        // Generate a single reusable 100k chunk to avoid holding 1M CurrencyQuote objects on heap
        int chunkSize = Math.min(count, 100_000);
        int chunks = count / chunkSize;
        Path file = dir.resolve("ram-probe-" + storage.id() + "-" + count + ".bin");

        // Prepare file once using FileChannel so all 3 methods start from identical 64 MiB file
        if (!Files.exists(file) || Files.size(file) != (long) count * CurrencyQuote.RECORD_SIZE) {
            List<CurrencyQuote> chunk = CurrencyQuote.generateDataset(chunkSize, CurrencyQuote.DEFAULT_SEED);
            try (var ch = java.nio.channels.FileChannel.open(
                    file,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.WRITE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
            )) {
                var buf = java.nio.ByteBuffer.allocateDirect(64 * 1024);
                for (int c = 0; c < chunks; c++) {
                    for (CurrencyQuote q : chunk) {
                        if (buf.remaining() < CurrencyQuote.RECORD_SIZE) {
                            buf.flip();
                            while (buf.hasRemaining()) ch.write(buf);
                            buf.clear();
                        }
                        q.writeTo(buf);
                    }
                }
                if (buf.position() > 0) {
                    buf.flip();
                    while (buf.hasRemaining()) ch.write(buf);
                    buf.clear();
                }
                ch.force(true);
            }
        }

        System.gc();
        Thread.sleep(100);
        MemoryTracker before = new MemoryTracker();
        before.sample();

        // Read entire 64 MiB file using the selected method
        long t0 = System.nanoTime();
        long checksum = 0L;
        switch (storage.id()) {
            case "raf" -> {
                byte[] raw = new byte[CurrencyQuote.RECORD_SIZE];
                var bb = java.nio.ByteBuffer.wrap(raw);
                try (var raf = new java.io.RandomAccessFile(file.toFile(), "r")) {
                    for (int i = 0; i < count; i++) {
                        raf.readFully(raw);
                        bb.clear();
                        checksum += bb.getLong();
                    }
                }
            }
            case "channel" -> {
                var buf = java.nio.ByteBuffer.allocateDirect(64 * 1024);
                try (var ch = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.READ)) {
                    while (ch.read(buf) != -1) {
                        buf.flip();
                        while (buf.remaining() >= CurrencyQuote.RECORD_SIZE) {
                            checksum += buf.getLong();
                            buf.position(buf.position() + CurrencyQuote.RECORD_SIZE - 8);
                        }
                        buf.compact();
                    }
                }
            }
            case "mmap" -> {
                try (var ch = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.READ)) {
                    var mbb = ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0L, ch.size());
                    for (int i = 0; i < count; i++) {
                        checksum += mbb.getLong();
                        mbb.position(mbb.position() + CurrencyQuote.RECORD_SIZE - 8);
                    }
                    // Keep reference alive for measurement
                    MemoryTracker during = new MemoryTracker();
                    during.sample();
                    long elapsed = System.nanoTime() - t0;
                    printRamProbe(storage.id(), count, Files.size(file), elapsed, checksum, before, during);
                    return;
                }
            }
        }
        long elapsed = System.nanoTime() - t0;
        MemoryTracker after = new MemoryTracker();
        after.sample();
        printRamProbe(storage.id(), count, Files.size(file), elapsed, checksum, before, after);
    }

    private static void printRamProbe(
            String method, int count, long fileBytes, long elapsedNs, long checksum,
            MemoryTracker before, MemoryTracker after
    ) {
        System.out.printf(
                Locale.ROOT,
                "{\"method\":\"%s\",\"count\":%d,\"file_mb\":%.2f,\"read_ms\":%.3f,\"checksum\":%d," +
                        "\"heap_before_mb\":%.2f,\"heap_after_mb\":%.2f," +
                        "\"direct_after_kb\":%.1f,\"mapped_after_kb\":%.1f," +
                        "\"rss_before_kb\":%d,\"rss_after_kb\":%d,\"rss_delta_kb\":%d," +
                        "\"rss_file_before_kb\":%d,\"rss_file_after_kb\":%d,\"rss_file_delta_kb\":%d," +
                        "\"vm_hwm_kb\":%d}%n",
                method, count, fileBytes / (1024.0 * 1024.0), toMs(elapsedNs), checksum,
                before.peakHeapUsedMb, after.peakHeapUsedMb,
                after.peakDirectKb, after.peakMappedKb,
                before.peakVmRssKb, after.peakVmRssKb, after.peakVmRssKb - before.peakVmRssKb,
                before.peakRssFileKb, after.peakRssFileKb, after.peakRssFileKb - before.peakRssFileKb,
                after.peakVmHwmKb
        );
    }

    private static final class MemoryTracker {
        double peakHeapUsedMb = 0.0;
        double peakRuntimeTotalMb = 0.0;
        double peakDirectKb = 0.0;
        double peakMappedKb = 0.0;
        long peakVmRssKb = 0L;
        long peakVmHwmKb = 0L;
        long peakRssFileKb = 0L;
        long peakRssAnonKb = 0L;

        void sample() {
            Runtime rt = Runtime.getRuntime();
            double totalMb = rt.totalMemory() / (1024.0 * 1024.0);
            double usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0);
            if (usedMb > peakHeapUsedMb) peakHeapUsedMb = usedMb;
            if (totalMb > peakRuntimeTotalMb) peakRuntimeTotalMb = totalMb;

            for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
                double kb = pool.getMemoryUsed() / 1024.0;
                if ("direct".equals(pool.getName()) && kb > peakDirectKb) {
                    peakDirectKb = kb;
                } else if ("mapped".equals(pool.getName()) && kb > peakMappedKb) {
                    peakMappedKb = kb;
                }
            }

            try {
                for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
                    if (line.startsWith("VmRSS:")) peakVmRssKb = Math.max(peakVmRssKb, parseKb(line));
                    else if (line.startsWith("VmHWM:")) peakVmHwmKb = Math.max(peakVmHwmKb, parseKb(line));
                    else if (line.startsWith("RssFile:")) peakRssFileKb = Math.max(peakRssFileKb, parseKb(line));
                    else if (line.startsWith("RssAnon:")) peakRssAnonKb = Math.max(peakRssAnonKb, parseKb(line));
                }
            } catch (IOException ignored) {
                // non-Linux fallback
            }
        }

        private static long parseKb(String line) {
            String[] parts = line.trim().split("\\s+");
            return parts.length >= 2 ? Long.parseLong(parts[1]) : 0L;
        }
    }

    private static double toMs(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double median(double[] values) {
        double[] copy = Arrays.copyOf(values, values.length);
        Arrays.sort(copy);
        int mid = copy.length / 2;
        return copy.length % 2 == 0 ? (copy[mid - 1] + copy[mid]) / 2.0 : copy[mid];
    }

    private static double mean(double[] values) {
        double sum = 0.0;
        for (double v : values) sum += v;
        return sum / values.length;
    }

    private static String sha256(Path file) throws IOException, NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] bytes = Files.readAllBytes(file);
        return HexFormat.of().formatHex(md.digest(bytes));
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--") && i + 1 < args.length) {
                map.put(args[i].substring(2), args[i + 1]);
                i++;
            }
        }
        return map;
    }
}
