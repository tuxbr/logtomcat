package br.isgh.logtomcat.agent;

/** Metadados de um arquivo de log exposto pelo agente. */
public class LogFileInfo {

    private final String name;
    private final long size;
    private final long lastModified;

    public LogFileInfo(String name, long size, long lastModified) {
        this.name = name;
        this.size = size;
        this.lastModified = lastModified;
    }

    public String getName() { return name; }

    public long getSize() { return size; }

    public long getLastModified() { return lastModified; }
}
