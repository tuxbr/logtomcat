package br.isgh.logtomcat.changelog;

import java.time.LocalDate;
import java.util.List;

/** Publicacao de novidades em changelog.json. {@code draft} ausente vale publicada; {@code version} e nula nas antigas. */
public record Release(int id, String version, LocalDate date, String lastCommit, Boolean draft, List<Item> items) {
    public enum Type { NOVO, MELHORIA, CORRECAO }
    public record Item(Type type, String text) {}

    boolean isPublished() { return !Boolean.TRUE.equals(draft); }

    /** Tem tudo o que o modal mostra. */
    boolean isComplete() {
        return date != null && items != null && !items.isEmpty() && items.stream()
                .allMatch(i -> i != null && i.type() != null && i.text() != null && !i.text().isBlank());
    }
}
