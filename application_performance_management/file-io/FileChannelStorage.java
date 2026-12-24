import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

public final class FileChannelStorage implements FileIoStorage {
    public static final int BUFFER_SIZE = 64 * 1024; // 64 KiB = 1 024 records

    @Override
    public String id() {
        return "channel";
    }

    @Override
    public WriteResult writeSequential(Path path, List<CurrencyQuote> quotes, boolean forceSync) throws IOException {
        Files.deleteIfExists(path);
        ByteBuffer buffer = ByteBuffer.allocateDirect(BUFFER_SIZE);

        long t0 = System.nanoTime();
        long tWriteEnd;
        long tSyncEnd;
        try (FileChannel channel = FileChannel.open(
                path,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING
        )) {
            for (CurrencyQuote quote : quotes) {
                if (buffer.remaining() < CurrencyQuote.RECORD_SIZE) {
                    flushBuffer(channel, buffer);
                }
                quote.writeTo(buffer);
            }
            if (buffer.position() > 0) {
                flushBuffer(channel, buffer);
            }
            tWriteEnd = System.nanoTime();
            if (forceSync) {
                channel.force(true);
            }
            tSyncEnd = System.nanoTime();
        }
        return new WriteResult(tWriteEnd - t0, tSyncEnd - tWriteEnd);
    }

    @Override
    public ReadResult readSequential(Path path, int expectedCount) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocateDirect(BUFFER_SIZE);
        long sum = 0L;
        int readCount = 0;

        long t0 = System.nanoTime();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            while (channel.read(buffer) != -1) {
                buffer.flip();
                while (buffer.remaining() >= CurrencyQuote.RECORD_SIZE) {
                    CurrencyQuote q = CurrencyQuote.readFrom(buffer);
                    if (!q.isChecksumValid()) {
                        throw new IOException("Corrupted record at index " + readCount);
                    }
                    sum += q.checksum();
                    readCount++;
                }
                buffer.compact();
            }
        }
        if (readCount != expectedCount) {
            throw new IOException("Expected " + expectedCount + " records, read " + readCount);
        }
        long elapsed = System.nanoTime() - t0;
        return new ReadResult(readCount, sum, elapsed);
    }

    @Override
    public ReadResult readRandom(Path path, int[] indices) throws IOException {
        ByteBuffer recordBuf = ByteBuffer.allocateDirect(CurrencyQuote.RECORD_SIZE);
        long sum = 0L;

        long t0 = System.nanoTime();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            for (int index : indices) {
                long offset = (long) index * CurrencyQuote.RECORD_SIZE;
                recordBuf.clear();
                readFullyAt(channel, recordBuf, offset);
                recordBuf.flip();
                CurrencyQuote q = CurrencyQuote.readFrom(recordBuf);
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
        ByteBuffer recordBuf = ByteBuffer.allocateDirect(CurrencyQuote.RECORD_SIZE);

        long t0 = System.nanoTime();
        long tWriteEnd;
        long tSyncEnd;
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            for (int index : indices) {
                long offset = (long) index * CurrencyQuote.RECORD_SIZE;
                recordBuf.clear();
                readFullyAt(channel, recordBuf, offset);
                recordBuf.flip();
                CurrencyQuote updated = CurrencyQuote.readFrom(recordBuf).withPriceDelta(bidDelta);
                recordBuf.clear();
                updated.writeTo(recordBuf);
                recordBuf.flip();
                writeFullyAt(channel, recordBuf, offset);
            }
            tWriteEnd = System.nanoTime();
            if (forceSync) {
                channel.force(true);
            }
            tSyncEnd = System.nanoTime();
        }
        return new WriteResult(tWriteEnd - t0, tSyncEnd - tWriteEnd);
    }

    @Override
    public CurrencyQuote readAt(Path path, int index) throws IOException {
        ByteBuffer recordBuf = ByteBuffer.allocate(CurrencyQuote.RECORD_SIZE);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            readFullyAt(channel, recordBuf, (long) index * CurrencyQuote.RECORD_SIZE);
            recordBuf.flip();
            return CurrencyQuote.readFrom(recordBuf);
        }
    }

    private static void flushBuffer(FileChannel channel, ByteBuffer buffer) throws IOException {
        buffer.flip();
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
        buffer.clear();
    }

    private static void readFullyAt(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int n = channel.read(buffer, pos);
            if (n < 0) {
                throw new IOException("Unexpected EOF at offset " + pos);
            }
            pos += n;
        }
    }

    private static void writeFullyAt(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            pos += channel.write(buffer, pos);
        }
    }
}
