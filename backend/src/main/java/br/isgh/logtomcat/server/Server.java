package br.isgh.logtomcat.server;

import jakarta.persistence.*;

@Entity
@Table(name = "server")
public class Server {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 100)
    private String name;
    @Column(name = "base_url", nullable = false, length = 500)
    private String baseUrl;
    @Column(name = "tomcat_version", length = 20)
    private String tomcatVersion;
    @Column(name = "token_enc", nullable = false, length = 500)
    private String tokenEnc;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ServerType type = ServerType.TOMCAT;

    /** Nulo = sem categoria. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ServerCategory category;

    /** Servidor desativado guarda cadastro e grupos, mas some para os leitores e o agente nao e consultado. */
    @Column(nullable = false)
    private boolean active = true;

    protected Server() {}

    public Server(String name, String baseUrl, String tomcatVersion, String tokenEnc) {
        this.name = name;
        this.baseUrl = baseUrl;
        this.tomcatVersion = tomcatVersion;
        this.tokenEnc = tokenEnc;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getTomcatVersion() { return tomcatVersion; }
    public void setTomcatVersion(String tomcatVersion) { this.tomcatVersion = tomcatVersion; }
    public ServerType getType() { return type; }
    public void setType(ServerType type) { this.type = type; }
    public ServerCategory getCategory() { return category; }
    public void setCategory(ServerCategory category) { this.category = category; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getTokenEnc() { return tokenEnc; }
    public void setTokenEnc(String tokenEnc) { this.tokenEnc = tokenEnc; }
}
