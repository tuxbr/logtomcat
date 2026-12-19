package br.isgh.logtomcat.agent;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Acompanha um arquivo de log: cada poll() devolve o que foi anexado desde o poll anterior.
 * Assume charset compativel com ASCII (\n e \r em um byte), como UTF-8 e ISO-8859-1.
 * Truncamento e detectado apenas por tamanho menor que a posicao (heuristica simples).
 * Nao mantem arquivo aberto entre polls e usa memoria limitada.
 */
public final class LogFollower {

    static final int MAX_READ_PER_POLL = 1048576;
    static final int MAX_PENDING_BYTES = 65536;

    private static final Pattern DATED = Pattern.compile("^catalina\\.\\d{4}-\\d{2}-\\d{2}\\.log$");

    private final LogFiles files;
    private final String fileName;
    private final Charset charset;
    private final Supplier<LocalDate> today;
    private static final Logger LOG = Logger.getLogger(LogFollower.class.getName());

    private final CharsetDecoder decoder;
    private byte[] pending = new byte[256];
    private int pendingLen;
    private long position;
    /**
     * Rotacao so e anunciada para quem comecou seguindo o arquivo atual: o do dia, ou o de ontem enquanto o do
     * dia ainda nao existe. Arquivo antigo aberto de proposito nunca rotaciona (o usuario quer ler aquele).
     */
    private boolean rotated;

    public LogFollower(LogFiles files, String fileName, Charset charset, Supplier<LocalDate> today) {
        this.files = files;
        this.fileName = fileName;
        this.charset = charset;
        this.decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        this.today = today;
        Path path = files.resolve(fileName)
                .orElseThrow(() -> new IllegalArgumentException("Arquivo de log inexistente: " + fileName));
        this.position = path.toFile().length();
        this.rotated = !isCurrentAtStart(fileName);
    }

    private boolean isCurrentAtStart(String name) {
        if (!DATED.matcher(name).matches()) return false;
        String todays = todayName();
        if (name.equals(todays)) return true;
        String yesterdays = "catalina." + today.get().minusDays(1) + ".log";
        return name.equals(yesterdays) && !files.resolve(todays).isPresent();
    }

    private String todayName() {
        return "catalina." + today.get() + ".log";
    }

    public List<FollowEvent> poll() {
        List<FollowEvent> events = new ArrayList<>();
        try {
            boolean drained = true;
            Optional<Path> path = files.resolve(fileName);
            if (path.isPresent()) {
                drained = readNew(path.get(), events);
            }
            if (drained) checkRotation(events);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.FINE, "Falha ao acompanhar " + fileName, e);
        }
        return events;
    }

    /** Devolve true quando o arquivo foi lido ate o fim. */
    private boolean readNew(Path path, List<FollowEvent> events) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            long size = raf.length();
            if (size < position) {
                pendingLen = 0;
                position = 0;
                events.add(FollowEvent.reset());
            }
            long available = size - position;
            if (available <= 0) return true;
            byte[] buf = new byte[(int) Math.min(available, MAX_READ_PER_POLL)];
            raf.seek(position);
            raf.readFully(buf);
            position += buf.length;
            List<String> lines = split(buf);
            if (!lines.isEmpty()) events.add(FollowEvent.lines(lines));
            return position >= size;
        }
    }

    private List<String> split(byte[] data) {
        List<String> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < data.length; i++) {
            if (data[i] == '\n') {
                append(data, start, i - start, lines);
                lines.add(decodePending());
                start = i + 1;
            }
        }
        append(data, start, data.length - start, lines);
        return lines;
    }

    private void append(byte[] data, int off, int len, List<String> lines) {
        while (len > 0) {
            if (pendingLen >= MAX_PENDING_BYTES) lines.add(decodePending());
            int n = Math.min(len, MAX_PENDING_BYTES - pendingLen);
            if (pendingLen + n > pending.length) {
                pending = Arrays.copyOf(pending, Math.min(MAX_PENDING_BYTES, Math.max(pending.length * 2, pendingLen + n)));
            }
            System.arraycopy(data, off, pending, pendingLen, n);
            pendingLen += n;
            off += n;
            len -= n;
        }
    }

    private String decodePending() {
        int len = pendingLen;
        pendingLen = 0;
        if (len > 0 && pending[len - 1] == '\r') len--;
        if (len == 0) return "";
        try {
            decoder.reset();
            return decoder.decode(ByteBuffer.wrap(pending, 0, len)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new IllegalStateException(e); // inexistente com REPLACE
        }
    }

    private void checkRotation(List<FollowEvent> events) {
        if (rotated) return;
        String current = todayName();
        if (!current.equals(fileName) && files.resolve(current).isPresent()) {
            rotated = true;
            if (pendingLen > 0) events.add(FollowEvent.lines(Arrays.asList(decodePending())));
            events.add(FollowEvent.rotated(current));
        }
    }
}
