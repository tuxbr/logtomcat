package br.isgh.logtomcat.changelog;

import java.time.LocalDate;
import java.util.List;

/** Publicacao de novidades em changelog.json. {@code draft} ausente vale publicada. */
public record Release(int id, LocalDate date, String lastCommit, Boolean draft, List<Item> items) {
    public enum Type { NOVO, MELHORIA, CORRECAO }
    public record Item(Type type, String text) {}

    boolean isPublished() { return !Boolean.TRUE.equals(draft); }
}
