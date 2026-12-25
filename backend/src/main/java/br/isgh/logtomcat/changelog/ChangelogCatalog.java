package br.isgh.logtomcat.changelog;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Novidades empacotadas no jar, lidas uma vez na subida. Arquivo invalido nao impede o painel de subir. */
@Component
public class ChangelogCatalog {
    private static final Logger log = LoggerFactory.getLogger(ChangelogCatalog.class);

    private final List<Release> published;

    public ChangelogCatalog(@Value("${logsmonitor.changelog.location:classpath:changelog.json}") Resource file,
                            JsonMapper json) {
        this.published = read(file, json);
    }

    /** Publicacoes revisadas, da mais recente para a mais antiga. */
    public List<Release> published() { return published; }

    private static List<Release> read(Resource file, JsonMapper json) {
        try (InputStream in = file.getInputStream()) {
            Release[] all = json.readValue(in, Release[].class);
            if (all == null || Arrays.asList(all).contains(null)) {
                throw new IOException("publicacao nula");
            }
            List<Release> published = Arrays.stream(all).filter(Release::isPublished)
                    .sorted(Comparator.comparingInt(Release::id).reversed()).toList();
            for (Release r : published) {
                if (!r.isComplete()) {
                    throw new IOException("publicacao " + r.id() + " sem data, itens, tipo ou texto");
                }
            }
            return published;
        } catch (IOException | JacksonException e) {
            log.warn("Novidades indisponiveis: falha ao ler {}: {}", file, e.getMessage());
            return List.of();
        }
    }
}
