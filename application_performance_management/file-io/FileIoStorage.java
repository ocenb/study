import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public interface FileIoStorage {
    String id();

    record WriteResult(long writeNanos, long syncNanos) {
        public long totalNanos() {
            return writeNanos + syncNanos;
        }
    }

    record ReadResult(int recordsRead, long digestSum, long elapsedNanos) {
    }

    WriteResult writeSequential(Path path, List<CurrencyQuote> quotes, boolean forceSync) throws IOException;

    ReadResult readSequential(Path path, int expectedCount) throws IOException;

    ReadResult readRandom(Path path, int[] indices) throws IOException;

    WriteResult updateRandomByOffset(Path path, int[] indices, double bidDelta, boolean forceSync) throws IOException;

    CurrencyQuote readAt(Path path, int index) throws IOException;
}
