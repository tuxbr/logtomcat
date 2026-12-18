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

    public LogSearcher(EntryParser parser, Charset charset, long maxScanBytes, long maxResultChars) {
        this.parser = parser;
        this.charset = charset;
        this.maxScanBytes = maxScanBytes;
        this.maxResultChars = maxResultChars;
    }

    public SearchResult search(Path file, SearchQuery q) throws IOException {
        Pattern pattern = q.compile();
        boolean timeFilter = q.getFrom() != null || q.getTo() != null;
        List<LogEntry> result = new ArrayList<LogEntry>();
        Scan scan = new Scan(result, pattern, q, timeFilter);

        try (CountingInputStream in = new CountingInputStream(Files.newInputStream(file));
             Reader reader = new InputStreamReader(in, charset.newDecoder()
                     .onMalformedInput(CodingErrorAction.REPLACE)
                     .onUnmappableCharacter(CodingErrorAction.REPLACE))) {
            LineReader lines = new LineReader(reader);
            while (true) {
                if (in.count > maxScanBytes && lines.hasMore()) {
                    scan.flush();
                    scan.truncated = true;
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

        boolean open;
        LocalDateTime ts;
        String level;
        StringBuilder text;
        boolean capped;

        Scan(List<LogEntry> result, Pattern pattern, SearchQuery q, boolean timeFilter) {
            this.result = result;
            this.pattern = pattern;
            this.q = q;
            this.timeFilter = timeFilter;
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
            if (pattern != null && !pattern.matcher(text).find()) {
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

        LineReader(Reader reader) {
            this.reader = reader;
        }

        private boolean fill() throws IOException {
            if (pos < len) {
                return true;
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
            return fill();
        }

        String readLine() throws IOException {
            if (!fill()) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            boolean skipped = false;
            while (fill()) {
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
