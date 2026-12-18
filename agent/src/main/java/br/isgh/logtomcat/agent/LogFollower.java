package br.isgh.logtomcat.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Acompanha um arquivo de log: cada poll() devolve o que foi anexado desde o poll anterior.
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
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private long position;
    private boolean rotated;

    public LogFollower(LogFiles files, String fileName, Charset charset, Supplier<LocalDate> today) {
        this.files = files;
        this.fileName = fileName;
        this.charset = charset;
        this.today = today;
        Path path = files.resolve(fileName)
                .orElseThrow(() -> new IllegalArgumentException("Arquivo de log inexistente: " + fileName));
        this.position = path.toFile().length();
    }

    public List<FollowEvent> poll() {
        List<FollowEvent> events = new ArrayList<>();
        try {
            Optional<Path> path = files.resolve(fileName);
            if (path.isPresent()) {
                readNew(path.get(), events);
            }
            checkRotation(events);
        } catch (IOException | RuntimeException e) {
            // nunca propaga: devolve o que ja foi coletado
        }
        return events;
    }

    private void readNew(Path path, List<FollowEvent> events) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            long size = raf.length();
            if (size < position) {
                pending.reset();
                position = 0;
                events.add(FollowEvent.reset());
            }
            long available = size - position;
            if (available <= 0) return;
            byte[] buf = new byte[(int) Math.min(available, MAX_READ_PER_POLL)];
            raf.seek(position);
            raf.readFully(buf);
            position += buf.length;
            List<String> lines = split(buf);
            if (!lines.isEmpty()) events.add(FollowEvent.lines(lines));
        }
    }

    private List<String> split(byte[] data) {
        List<String> lines = new ArrayList<>();
        for (byte b : data) {
            if (b == '\n') {
                lines.add(decodePending());
            } else {
                if (pending.size() >= MAX_PENDING_BYTES) lines.add(decodePending());
                pending.write(b);
            }
        }
        return lines;
    }

    private String decodePending() {
        byte[] bytes = pending.toByteArray();
        pending.reset();
        int len = bytes.length;
        if (len > 0 && bytes[len - 1] == '\r') len--;
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes, 0, len)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return new String(bytes, 0, len, charset);
        }
    }

    private void checkRotation(List<FollowEvent> events) {
        if (rotated || !DATED.matcher(fileName).matches()) return;
        String current = "catalina." + today.get() + ".log";
        if (!current.equals(fileName) && files.resolve(current).isPresent()) {
            rotated = true;
            events.add(FollowEvent.rotated(current));
        }
    }
}
