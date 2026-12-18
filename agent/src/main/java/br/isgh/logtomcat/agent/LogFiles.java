package br.isgh.logtomcat.agent;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Acesso somente leitura aos arquivos catalina.* da pasta de logs. */
public final class LogFiles {

    static final Pattern NAME = Pattern.compile("^catalina(\\.out|\\.\\d{4}-\\d{2}-\\d{2}\\.log)$");
    private static final String OUT = "catalina.out";

    private final Path logsDir;

    public LogFiles(Path logsDir) {
        this.logsDir = logsDir.toAbsolutePath().normalize();
    }

    /** catalina.out primeiro, depois os arquivos datados do mais novo para o mais antigo. */
    public List<LogFileInfo> list() {
        List<LogFileInfo> result = new ArrayList<>();
        if (!Files.isDirectory(logsDir)) return result;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(logsDir)) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                if (NAME.matcher(name).matches() && Files.isRegularFile(p)) {
                    LogFileInfo info = info(p);
                    if (info != null) result.add(info);
                }
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Collections.sort(result, new Comparator<LogFileInfo>() {
            @Override
            public int compare(LogFileInfo a, LogFileInfo b) {
                boolean ao = OUT.equals(a.getName()), bo = OUT.equals(b.getName());
                if (ao != bo) return ao ? -1 : 1;
                return b.getName().compareTo(a.getName());
            }
        });
        return result;
    }

    /** Metadados do arquivo, ou {@code null} se ele sumiu (ex.: rotação entre a varredura e a leitura). */
    static LogFileInfo info(Path p) {
        try {
            return new LogFileInfo(p.getFileName().toString(), Files.size(p), Files.getLastModifiedTime(p).toMillis());
        } catch (IOException e) {
            return null;
        }
    }

    public Optional<Path> resolve(String name) {
        if (name == null || !NAME.matcher(name).matches()) return Optional.empty();
        Path p = logsDir.resolve(name).normalize();
        if (!p.startsWith(logsDir) || !Files.isRegularFile(p)) return Optional.empty();
        return Optional.of(p);
    }
}
