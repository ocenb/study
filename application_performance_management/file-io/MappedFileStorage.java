import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

public final class MappedFileStorage implements FileIoStorage {
    @Override
    public String id() {
        return "mmap";
    }

    @Override
    public WriteResult writeSequential(Path path, List<CurrencyQuote> quotes, boolean forceSync) throws IOException {
        Files.deleteIfExists(path);
        long totalBytes = (long) quotes.size() * CurrencyQuote.RECORD_SIZE;

        long t0 = System.nanoTime();
        long tWriteEnd;
        long tSyncEnd;
        try (FileChannel channel = FileChannel.open(
                path,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING
        )) {
            MappedByteBuffer mbb = channel.map(FileChannel.MapMode.READ_WRITE, 0L, totalBytes);
            for (CurrencyQuote quote : quotes) {
                quote.writeTo(mbb);
            }
            tWriteEnd = System.nanoTime();
            if (forceSync) {
                mbb.force();
            }
            tSyncEnd = System.nanoTime();
        }
        return new WriteResult(tWriteEnd - t0, tSyncEnd - tWriteEnd);
    }

    @Override
    public ReadResult readSequential(Path path, int expectedCount) throws IOException {
        long totalBytes = (long) expectedCount * CurrencyQuote.RECORD_SIZE;
        long sum = 0L;

        long t0 = System.nanoTime();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            MappedByteBuffer mbb = channel.map(FileChannel.MapMode.READ_ONLY, 0L, totalBytes);
            for (int i = 0; i < expectedCount; i++) {
                CurrencyQuote q = CurrencyQuote.readFrom(mbb);
                if (!q.isChecksumValid()) {
                    throw new IOException("Corrupted record at index " + i);
                }
                sum += q.checksum();
            }
        }
        long elapsed = System.nanoTime() - t0;
        return new ReadResult(expectedCount, sum, elapsed);
    }

    @Override
    public ReadResult readRandom(Path path, int[] indices) throws IOException {
        long sum = 0L;

        long t0 = System.nanoTime();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            long size = channel.size();
            MappedByteBuffer mbb = channel.map(FileChannel.MapMode.READ_ONLY, 0L, size);
            for (int index : indices) {
                int offset = index * CurrencyQuote.RECORD_SIZE;
                mbb.position(offset);
                CurrencyQuote q = CurrencyQuote.readFrom(mbb);
                if (!q.isChecksumValid() || q.id() != index) {
                    throw new IOException("Random read mismatch at index " + index);
                }
                sum += q.checksum();
            }
        }
        long elapsed = System.nanoTime() - t0;
        return new ReadResult(indices.length, sum, elapsed);
    }

    @Override
    public WriteResult updateRandomByOffset(Path path, int[] indices, double bidDelta, boolean forceSync) throws IOException {
        long t0 = System.nanoTime();
        long tWriteEnd;
        long tSyncEnd;
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            long size = channel.size();
            MappedByteBuffer mbb = channel.map(FileChannel.MapMode.READ_WRITE, 0L, size);
            for (int index : indices) {
                int offset = index * CurrencyQuote.RECORD_SIZE;
                mbb.position(offset);
                CurrencyQuote updated = CurrencyQuote.readFrom(mbb).withPriceDelta(bidDelta);
                mbb.position(offset);
                updated.writeTo(mbb);
            }
            tWriteEnd = System.nanoTime();
            if (forceSync) {
                mbb.force();
            }
            tSyncEnd = System.nanoTime();
        }
        return new WriteResult(tWriteEnd - t0, tSyncEnd - tWriteEnd);
    }

    @Override
    public CurrencyQuote readAt(Path path, int index) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            MappedByteBuffer mbb = channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    (long) index * CurrencyQuote.RECORD_SIZE,
                    CurrencyQuote.RECORD_SIZE
            );
            return CurrencyQuote.readFrom(mbb);
        }
    }
}
