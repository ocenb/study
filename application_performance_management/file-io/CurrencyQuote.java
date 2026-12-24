import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.zip.CRC32;

public record CurrencyQuote(
        long id,
        long timestampEpochMs,
        String pair,
        double bid,
        double ask,
        double volume,
        int flags,
        int checksum,
        long sequenceTag
) {
    public static final int RECORD_SIZE = 64;
    public static final long DEFAULT_SEED = 20261224L;
    public static final int FLAG_ACTIVE = 1;
    public static final int FLAG_UPDATED = 1 << 1;

    private static final String[] PAIRS = {
            "USD/RUB ", "EUR/RUB ", "CNY/RUB ", "EUR/USD ",
            "GBP/USD ", "USD/JPY ", "USD/CHF ", "BTC/USDT"
    };

    private static final double[] BASE_RATES = {
            92.50, 99.80, 12.75, 1.0820,
            1.2680, 154.20, 0.8840, 96500.0
    };

    public static CurrencyQuote create(
            long id,
            long timestampEpochMs,
            String pair,
            double bid,
            double ask,
            double volume,
            int flags,
            long sequenceTag
    ) {
        String normalizedPair = normalizePair(pair);
        int crc = computeChecksum(id, timestampEpochMs, normalizedPair, bid, ask, volume, flags, sequenceTag);
        return new CurrencyQuote(id, timestampEpochMs, normalizedPair, bid, ask, volume, flags, crc, sequenceTag);
    }

    public CurrencyQuote withPriceDelta(double delta) {
        double newBid = Math.round((bid + delta) * 10000.0) / 10000.0;
        double newAsk = Math.round((ask + delta) * 10000.0) / 10000.0;
        int newFlags = flags | FLAG_UPDATED;
        long newTag = sequenceTag + 1;
        return create(id, timestampEpochMs + 1000L, pair, newBid, newAsk, volume, newFlags, newTag);
    }

    public boolean isChecksumValid() {
        return checksum == computeChecksum(id, timestampEpochMs, pair, bid, ask, volume, flags, sequenceTag);
    }

    public static String normalizePair(String raw) {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(i < raw.length() ? raw.charAt(i) : ' ');
        }
        return sb.toString();
    }

    public static int computeChecksum(
            long id,
            long timestampEpochMs,
            String pair,
            double bid,
            double ask,
            double volume,
            int flags,
            long sequenceTag
    ) {
        byte[] tmp = new byte[60];
        ByteBuffer bb = ByteBuffer.wrap(tmp);
        bb.putLong(id);
        bb.putLong(timestampEpochMs);
        bb.put(pair.getBytes(StandardCharsets.US_ASCII), 0, 8);
        bb.putDouble(bid);
        bb.putDouble(ask);
        bb.putDouble(volume);
        bb.putInt(flags);
        bb.putLong(sequenceTag);
        CRC32 crc32 = new CRC32();
        crc32.update(tmp);
        return (int) crc32.getValue();
    }

    public void writeTo(ByteBuffer buffer) {
        buffer.putLong(id);
        buffer.putLong(timestampEpochMs);
        for (int i = 0; i < 8; i++) {
            buffer.put((byte) pair.charAt(i));
        }
        buffer.putDouble(bid);
        buffer.putDouble(ask);
        buffer.putDouble(volume);
        buffer.putInt(flags);
        buffer.putInt(checksum);
        buffer.putLong(sequenceTag);
    }

    public static CurrencyQuote readFrom(ByteBuffer buffer) {
        long id = buffer.getLong();
        long ts = buffer.getLong();
        byte[] pairBytes = new byte[8];
        buffer.get(pairBytes);
        String pair = new String(pairBytes, StandardCharsets.US_ASCII);
        double bid = buffer.getDouble();
        double ask = buffer.getDouble();
        double volume = buffer.getDouble();
        int flags = buffer.getInt();
        int checksum = buffer.getInt();
        long sequenceTag = buffer.getLong();
        return new CurrencyQuote(id, ts, pair, bid, ask, volume, flags, checksum, sequenceTag);
    }

    public static List<CurrencyQuote> generateDataset(int count, long seed) {
        SplittableRandom rng = new SplittableRandom(seed);
        List<CurrencyQuote> list = new ArrayList<>(count);
        long baseTime = 1766534400000L; // 2025-12-24T00:00:00Z
        for (int i = 0; i < count; i++) {
            int p = i % PAIRS.length;
            double base = BASE_RATES[p];
            double jitter = (rng.nextDouble() - 0.5) * base * 0.04;
            double bid = Math.round((base + jitter) * 10000.0) / 10000.0;
            double spread = Math.max(0.0002, Math.round(base * 0.0005 * 10000.0) / 10000.0);
            double ask = Math.round((bid + spread) * 10000.0) / 10000.0;
            double volume = Math.round((100.0 + rng.nextDouble() * 50000.0) * 100.0) / 100.0;
            long ts = baseTime + i * 250L;
            list.add(create(i, ts, PAIRS[p], bid, ask, volume, FLAG_ACTIVE, 1L));
        }
        return list;
    }

    public static int[] generateRandomIndices(int recordCount, int lookupCount, long seed) {
        SplittableRandom rng = new SplittableRandom(seed);
        int[] indices = new int[lookupCount];
        for (int i = 0; i < lookupCount; i++) {
            indices[i] = rng.nextInt(recordCount);
        }
        return indices;
    }

    public String toCsvRow() {
        return String.format(
                java.util.Locale.ROOT,
                "%d,%d,%s,%.4f,%.4f,%.2f,%d,%d,%d",
                id, timestampEpochMs, pair.trim(), bid, ask, volume, flags, checksum, sequenceTag
        );
    }
}
