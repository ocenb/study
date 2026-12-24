import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class RandomAccessFileStorage implements FileIoStorage {
    @Override
    public String id() {
        return "raf";
    }

    @Override
    public WriteResult writeSequential(Path path, List<CurrencyQuote> quotes, boolean forceSync) throws IOException {
        Files.deleteIfExists(path);
        byte[] raw = new byte[CurrencyQuote.RECORD_SIZE];
        ByteBuffer buffer = ByteBuffer.wrap(raw);

        long t0 = System.nanoTime();
        long tWriteEnd;
        long tSyncEnd;
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "rw")) {
            for (CurrencyQuote quote : quotes) {
                buffer.clear();
                quote.writeTo(buffer);
                raf.write(raw);
            }
            tWriteEnd = System.nanoTime();
            if (forceSync) {
                raf.getFD().sync();
            }
            tSyncEnd = System.nanoTime();
        }
        return new WriteResult(tWriteEnd - t0, tSyncEnd - tWriteEnd);
    }

    @Override
    public ReadResult readSequential(Path path, int expectedCount) throws IOException {
        byte[] raw = new byte[CurrencyQuote.RECORD_SIZE];
        ByteBuffer buffer = ByteBuffer.wrap(raw);
        long sum = 0L;

        long t0 = System.nanoTime();
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            raf.seek(0L);
            for (int i = 0; i < expectedCount; i++) {
                raf.readFully(raw);
                buffer.clear();
                CurrencyQuote q = CurrencyQuote.readFrom(buffer);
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
        byte[] raw = new byte[CurrencyQuote.RECORD_SIZE];
        ByteBuffer buffer = ByteBuffer.wrap(raw);
        long sum = 0L;

        long t0 = System.nanoTime();
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            for (int index : indices) {
                long offset = (long) index * CurrencyQuote.RECORD_SIZE;
                raf.seek(offset);
                raf.readFully(raw);
                buffer.clear();
                CurrencyQuote q = CurrencyQuote.readFrom(buffer);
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
        byte[] raw = new byte[CurrencyQuote.RECORD_SIZE];
        ByteBuffer buffer = ByteBuffer.wrap(raw);

        long t0 = System.nanoTime();
        long tWriteEnd;
        long tSyncEnd;
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "rw")) {
            for (int index : indices) {
                long offset = (long) index * CurrencyQuote.RECORD_SIZE;
                raf.seek(offset);
                raf.readFully(raw);
                buffer.clear();
                CurrencyQuote updated = CurrencyQuote.readFrom(buffer).withPriceDelta(bidDelta);
                buffer.clear();
                updated.writeTo(buffer);
                raf.seek(offset);
                raf.write(raw);
            }
            tWriteEnd = System.nanoTime();
            if (forceSync) {
                raf.getFD().sync();
            }
            tSyncEnd = System.nanoTime();
        }
        return new WriteResult(tWriteEnd - t0, tSyncEnd - tWriteEnd);
    }

    @Override
    public CurrencyQuote readAt(Path path, int index) throws IOException {
        byte[] raw = new byte[CurrencyQuote.RECORD_SIZE];
        ByteBuffer buffer = ByteBuffer.wrap(raw);
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            raf.seek((long) index * CurrencyQuote.RECORD_SIZE);
            raf.readFully(raw);
            buffer.clear();
            return CurrencyQuote.readFrom(buffer);
        }
    }
}
