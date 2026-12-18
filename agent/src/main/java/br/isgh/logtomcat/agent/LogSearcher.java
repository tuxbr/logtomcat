package br.isgh.logtomcat.agent;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Busca sequencial por texto/regex e intervalo de datas, com uso de memória limitado. */
public class LogSearcher {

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

        try (CountingInputStream in = new CountingInputStream(Files.newInputStream(file));
             Reader reader = new InputStreamReader(in, charset.newDecoder()
                     .onMalformedInput(CodingErrorAction.REPLACE)
                     .onUnmappableCharacter(CodingErrorAction.REPLACE))) {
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
        return new SearchResult(result, scan.truncated);
    }

    /** Estado da varredura: entrada em construção e resultados acumulados. */
    private final class Scan {
        final List<LogEntry> result;
        final Pattern pattern;
        final SearchQuery q;
        final boolean timeFilter;
        boolean truncated;
        boolean done;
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
                start(null, null, line);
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
