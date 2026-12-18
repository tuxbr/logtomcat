package br.isgh.logtomcat.agent;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/** Configuração do agente. Prioridade: variável LOGAGENT_* > properties > padrão. */
public final class AgentConfig {

    private final Path logsDir;
    private final Charset charset;
    private final int maxLines;
    private final long maxScanBytes;
    private final long maxTailBytes;
    private final int maxStreams;
    private final String authToken;
    private final String timestampPattern;

    private AgentConfig(Path logsDir, Charset charset, int maxLines, long maxScanBytes, long maxTailBytes, int maxStreams,
                        String authToken, String timestampPattern) {
        this.logsDir = logsDir;
        this.charset = charset;
        this.maxLines = maxLines;
        this.maxScanBytes = maxScanBytes;
        this.maxTailBytes = maxTailBytes;
        this.maxStreams = maxStreams;
        this.authToken = authToken;
        this.timestampPattern = timestampPattern;
    }

    public static AgentConfig from(Properties props, Map<String, String> env, String catalinaBase) {
        String dir = value("logs.dir", props, env, null);
        Path logsDir = dir != null ? Paths.get(dir) : Paths.get(catalinaBase, "logs");
        return new AgentConfig(
                logsDir,
                Charset.forName(value("charset", props, env, "UTF-8")),
                Integer.parseInt(value("max.lines", props, env, "10000")),
                Long.parseLong(value("max.scan.bytes", props, env, "268435456")),
                Long.parseLong(value("max.tail.bytes", props, env, "16777216")),
                Integer.parseInt(value("max.streams", props, env, "10")),
                value("auth.token", props, env, null),
                value("timestamp.pattern", props, env, "dd-MMM-yyyy HH:mm:ss.SSS"));
    }

    private static String value(String key, Properties props, Map<String, String> env, String def) {
        String envKey = "LOGAGENT_" + key.toUpperCase(Locale.ROOT).replace('.', '_');
        String v = env.get(envKey);
        if (v == null || v.trim().isEmpty()) v = props.getProperty(key);
        if (v == null || v.trim().isEmpty()) return def;
        return v.trim();
    }

    public Path logsDir() { return logsDir; }

    public Charset charset() { return charset; }

    public int maxLines() { return maxLines; }

    public long maxScanBytes() { return maxScanBytes; }

    /** Limite de bytes lidos do fim do arquivo na consulta das últimas linhas. */
    public long maxTailBytes() { return maxTailBytes; }

    public int maxStreams() { return maxStreams; }

    /** Pode ser {@code null}; sem token o agente responde 503. */
    public String authToken() { return authToken; }

    public String timestampPattern() { return timestampPattern; }
}
