package br.isgh.logtomcat.agent;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.io.Reader;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Busca sequencial por texto/regex e intervalo de datas, com uso de memória limitado.
 * <p>Onde a varredura começa (o log é cronológico):
 * <ul>
 * <li>com {@code from}: busca binária por offset até perto da primeira entrada com timestamp &ge; from, e varre
 * dali para a frente até {@code maxScanBytes};</li>
 * <li>sem {@code from}, se o trecho relevante (o arquivo todo, ou até a primeira entrada depois de {@code to})
 * passa de {@code maxScanBytes}: varre só os últimos {@code maxScanBytes} desse trecho, a partir de um início de
 * linha, e marca {@code truncated} (o começo ficou de fora).</li>
 * </ul>
 */
public class LogSearcher {

    /** A busca binária para quando o intervalo fica menor que isto; o resto é varrido linha a linha. */
    static final long PROBE_WINDOW = 65536;
    /** Uma sondagem lê no máximo isto procurando uma linha com timestamp (stack traces longos). */
    static final long PROBE_MAX_BYTES = 1048576;
    /** Bytes do início da linha decodificados para ler o timestamp. */
    private static final int PROBE_PREFIX = 256;

    static final int MAX_LINE_CHARS = 65536;
    static final int MAX_ENTRY_CHARS = 1048576;
    static final String TRUNCATED_SUFFIX = " \u2026[truncado]";

    private final EntryParser parser;
    private final Charset charset;
    private final long maxScanBytes;
    private final long maxResultChars;
    private final long timeBudgetMillis;

    public LogSearcher(EntryParser parser, Charset charset, long maxScanBytes, long maxResultChars) {
        this(parser, charset, maxScanBytes, maxResultChars, 10_000);
    }

    public LogSearcher(EntryParser parser, Charset charset, long maxScanBytes, long maxResultChars,
                       long timeBudgetMillis) {
        this.timeBudgetMillis = timeBudgetMillis;
        this.parser = parser;
        this.charset = charset;
        this.maxScanBytes = maxScanBytes;
        this.maxResultChars = maxResultChars;
    }

    public SearchResult search(Path file, SearchQuery q) throws IOException {
        Pattern pattern = q.compile();
        boolean timeFilter = q.getFrom() != null || q.getTo() != null;
        List<LogEntry> result = new ArrayList<LogEntry>();
        Scan scan = new Scan(result, pattern, q, timeFilter,
                System.nanoTime() + timeBudgetMillis * 1_000_000L);

        long start;
        long end; // a varredura nunca passa daqui (Long.MAX_VALUE: até o fim ou um limite)
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
            long size = raf.length();
            if (q.getFrom() != null) {
                start = boundary(raf, size, q.getFrom(), false, scan)[0];
                end = Long.MAX_VALUE;
            } else {
                end = q.getTo() != null ? boundary(raf, size, q.getTo(), true, scan)[1] : size;
                start = end > maxScanBytes ? lineStartAtOrAfter(raf, end - maxScanBytes, end) : 0;
                if (start > 0) {
                    scan.truncated = true; // o começo do arquivo ficou de fora
                }
            }
        } catch (ScanLimitException e) {
            return new SearchResult(result, true); // prazo esgotado ainda na busca binária
        }
        scan.midFile = start > 0;

        try (SeekableByteChannel ch = Files.newByteChannel(file)) {
            ch.position(start);
            InputStream raw = Channels.newInputStream(ch);
            if (end != Long.MAX_VALUE) {
                raw = new BoundedInputStream(raw, end - start);
            }
            try (CountingInputStream in = new CountingInputStream(raw);
                 Reader reader = new InputStreamReader(in, charset.newDecoder()
                         .onMalformedInput(CodingErrorAction.REPLACE)
                         .onUnmappableCharacter(CodingErrorAction.REPLACE))) {
                scan(in, reader, scan);
            }
        }
        return new SearchResult(result, scan.truncated);
    }

    private void scan(CountingInputStream in, Reader reader, Scan scan) throws IOException {
        SearchQuery q = scan.q;
        LineReader lines = new LineReader(reader, in, maxScanBytes);
        try {
            while (true) {
                scan.checkDeadline();
                if (in.count > maxScanBytes && lines.hasMore()) {
                    scan.truncated = true; // entrada pendente (possivelmente cortada) é descartada
                    break;
                }
                String line = lines.readLine();
                if (line == null) {
                    scan.flush();
                    break;
                }
                LocalDateTime ts = parser.parseTimestamp(line);
                if (ts != null) {
                    scan.flush();
                    if (scan.done) {
                        break;
                    }
                    if (q.getTo() != null && ts.isAfter(q.getTo())) {
                        break; // log em ordem cronológica: nada mais dentro do intervalo
                    }
                    scan.start(ts, parser.parseLevel(line), line);
                } else {
                    scan.continuation(line);
                }
            }
        } catch (ScanLimitException e) {
            scan.truncated = true; // limite de bytes ou de tempo; entrada pendente descartada
        }
    }

    /**
     * Busca binária da fronteira entre as entradas "antes" e "depois" de {@code t}: "depois" é ts &ge; t
     * ({@code afterIsStrict} falso) ou ts &gt; t (verdadeiro). Devolve {lo, hi}: offsets de início de linha com
     * lo &le; primeira entrada "depois" &le; hi (hi = tamanho do arquivo quando não há sondagem "depois").
     */
    private long[] boundary(RandomAccessFile raf, long size, LocalDateTime t, boolean afterIsStrict, Scan scan)
            throws IOException {
        long lo = 0;
        long hi = size;
        long hiLine = size;
        while (hi - lo > PROBE_WINDOW) {
            scan.checkDeadline();
            long mid = lo + (hi - lo) / 2;
            long[] probe = new long[1];
            LocalDateTime ts = probe(raf, mid, size, probe);
            if (ts == null) {
                hi = mid; // sem timestamp perto: conservador, começa antes
            } else if (afterIsStrict ? ts.isAfter(t) : !ts.isBefore(t)) {
                hi = mid;
                hiLine = Math.min(hiLine, probe[0]);
            } else {
                lo = probe[0];
                hi = Math.max(hi, lo);
            }
        }
        return new long[] {lo, hiLine};
    }

    /** Timestamp da primeira linha com timestamp que começa em pos ou depois; lineStart[0] recebe o offset. */
    private LocalDateTime probe(RandomAccessFile raf, long pos, long size, long[] lineStart) throws IOException {
        long limit = Math.min(size, pos + PROBE_MAX_BYTES);
        PositionedReader r = new PositionedReader(raf, pos > 0 ? pos - 1 : 0, limit);
        if (pos > 0 && !r.skipLine()) {
            return null;
        }
        while (true) {
            long at = r.position();
            byte[] prefix = r.linePrefix(PROBE_PREFIX);
            if (prefix == null) {
                return null;
            }
            LocalDateTime ts = parser.parseTimestamp(new String(prefix, charset));
            if (ts != null) {
                lineStart[0] = at;
                return ts;
            }
        }
    }

    /** Início da primeira linha que começa em pos ou depois (até limit; limit se não houver). */
    private static long lineStartAtOrAfter(RandomAccessFile raf, long pos, long limit) throws IOException {
        if (pos <= 0) {
            return 0;
        }
        PositionedReader r = new PositionedReader(raf, pos - 1, limit);
        return r.skipLine() ? r.position() : limit;
    }

    /** Estado da varredura: entrada em construção e resultados acumulados. */
    private final class Scan {
        final List<LogEntry> result;
        final Pattern pattern;
        final SearchQuery q;
        final boolean timeFilter;
        boolean truncated;
        boolean done;
        /** A varredura começou no meio do arquivo: linhas de continuação antes da 1a entrada são descartadas. */
        boolean midFile;
        long resultChars;
        final long deadline;
        int checks;

        boolean open;
        LocalDateTime ts;
        String level;
        StringBuilder text;
        boolean capped;

        Scan(List<LogEntry> result, Pattern pattern, SearchQuery q, boolean timeFilter, long deadline) {
            this.deadline = deadline;
            this.result = result;
            this.pattern = pattern;
            this.q = q;
            this.timeFilter = timeFilter;
        }

        void checkDeadline() {
            if (System.nanoTime() - deadline > 0) {
                throw new ScanLimitException();
            }
        }

        void start(LocalDateTime ts, String level, String line) {
            this.open = true;
            this.ts = ts;
            this.level = level;
            this.text = new StringBuilder(line);
            this.capped = false;
        }

        void continuation(String line) {
            if (!open) {
                if (!midFile) {
                    start(null, null, line);
                }
                return;
            }
            if (capped) {
                return;
            }
            if (text.length() + 1 + line.length() > MAX_ENTRY_CHARS) {
                text.append(TRUNCATED_SUFFIX);
                capped = true;
            } else {
                text.append('\n').append(line);
            }
        }

        void flush() {
            if (!open) {
                return;
            }
            open = false;
            if (timeFilter && (ts == null
                    || (q.getFrom() != null && ts.isBefore(q.getFrom()))
                    || (q.getTo() != null && ts.isAfter(q.getTo())))) {
                return;
            }
            if (pattern != null && !pattern.matcher(new DeadlineSequence(text, this)).find()) {
                return;
            }
            if (result.size() >= q.getLimit() || resultChars + text.length() > maxResultChars) {
                truncated = true;
                done = true;
                return;
            }
            resultChars += text.length();
            result.add(new LogEntry(ts, level, text.toString()));
        }
    }

    /** Lê linhas com no máximo MAX_LINE_CHARS guardados; o excedente é descartado. */
    private static final class LineReader {
        private final Reader reader;
        private final char[] buf = new char[8192];
        private int pos;
        private int len;

        private final CountingInputStream counter;
        private final long maxBytes;

        LineReader(Reader reader, CountingInputStream counter, long maxBytes) {
            this.reader = reader;
            this.counter = counter;
            this.maxBytes = maxBytes;
        }

        private boolean fill(boolean midLine) throws IOException {
            if (pos < len) {
                return true;
            }
            if (midLine && counter.count > maxBytes) {
                throw new ScanLimitException();
            }
            int n;
            do {
                n = reader.read(buf, 0, buf.length);
            } while (n == 0);
            if (n < 0) {
                return false;
            }
            pos = 0;
            len = n;
            return true;
        }

        boolean hasMore() throws IOException {
            return fill(false);
        }

        String readLine() throws IOException {
            if (!fill(false)) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            boolean skipped = false;
            while (fill(true)) {
                char c = buf[pos++];
                if (c == '\n') {
                    break;
                }
                if (sb.length() < MAX_LINE_CHARS) {
                    sb.append(c);
                } else {
                    skipped = true;
                }
            }
            if (!skipped && sb.length() > 0 && sb.charAt(sb.length() - 1) == '\r') {
                sb.setLength(sb.length() - 1);
            }
            return sb.toString();
        }
    }

    /** Interrompe a varredura por estouro de bytes ou de tempo. */
    private static final class ScanLimitException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ScanLimitException() {
            super(null, null, false, false);
        }
    }

    /** CharSequence que verifica o prazo a cada 4096 acessos, para abortar regex patológica. */
    private static final class DeadlineSequence implements CharSequence {
        private final CharSequence delegate;
        private final Scan scan;

        DeadlineSequence(CharSequence delegate, Scan scan) {
            this.delegate = delegate;
            this.scan = scan;
        }

        @Override
        public int length() {
            return delegate.length();
        }

        @Override
        public char charAt(int index) {
            if ((++scan.checks & 0xFFF) == 0) {
                scan.checkDeadline();
            }
            return delegate.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return delegate.subSequence(start, end);
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }

    /** Leitura bufferizada de bytes a partir de um offset, sem passar de limit. */
    private static final class PositionedReader {
        private final RandomAccessFile raf;
        private final long limit;
        private final byte[] buf = new byte[8192];
        private long bufStart;
        private int pos;
        private int len;

        PositionedReader(RandomAccessFile raf, long from, long limit) {
            this.raf = raf;
            this.limit = limit;
            this.bufStart = from;
        }

        long position() {
            return bufStart + pos;
        }

        /** -1 no limite ou no fim do arquivo. */
        private int next() throws IOException {
            if (pos == len) {
                bufStart += len;
                pos = 0;
                len = 0;
                long room = limit - bufStart;
                if (room <= 0) {
                    return -1;
                }
                raf.seek(bufStart);
                int n = raf.read(buf, 0, (int) Math.min(buf.length, room));
                if (n <= 0) {
                    return -1;
                }
                len = n;
            }
            return buf[pos++] & 0xFF;
        }

        /** Consome até o próximo \n, inclusive; false se chegou ao limite antes. */
        boolean skipLine() throws IOException {
            int b;
            while ((b = next()) != -1) {
                if (b == '\n') {
                    return true;
                }
            }
            return false;
        }

        /** Primeiros max bytes da linha atual, consumindo a linha inteira; null se não há linha completa. */
        byte[] linePrefix(int max) throws IOException {
            byte[] out = new byte[max];
            int n = 0;
            int b;
            while ((b = next()) != -1) {
                if (b == '\n') {
                    return java.util.Arrays.copyOf(out, n);
                }
                if (n < max) {
                    out[n++] = (byte) b;
                }
            }
            return null;
        }
    }

    /** Lê no máximo remaining bytes do stream de baixo. */
    private static final class BoundedInputStream extends FilterInputStream {
        private long remaining;

        BoundedInputStream(InputStream in, long remaining) {
            super(in);
            this.remaining = remaining;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int b = super.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int n = super.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }
    }

    private static final class CountingInputStream extends FilterInputStream {
        long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
            }
            return n;
        }
    }
}
