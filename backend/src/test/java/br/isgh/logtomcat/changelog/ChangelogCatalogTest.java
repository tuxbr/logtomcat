package br.isgh.logtomcat.changelog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

class ChangelogCatalogTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static ChangelogCatalog catalog(String file) {
        return new ChangelogCatalog(new ClassPathResource(file), JSON);
    }

    @Test
    void publicadasEmOrdemDecrescenteSemRascunho() {
        assertThat(catalog("changelog-test.json").published()).extracting(Release::id)
                .containsExactly(7, 6, 5, 4, 3, 2, 1);
    }

    @Test
    void arquivoInvalidoResultaEmListaVazia() {
        assertThat(catalog("changelog-invalido.json").published()).isEmpty();
    }

    /** O build Docker pula os testes; aqui um erro de revisao no arquivo real aparece antes. */
    @Test
    void arquivoRealEValido() throws Exception {
        Release[] all;
        try (var in = new ClassPathResource("changelog.json").getInputStream()) {
            all = JSON.readValue(in, Release[].class);
        }
        assertThat(all).extracting(Release::id).doesNotHaveDuplicates();
        assertThat(all).allSatisfy(r -> {
            assertThat(r.date()).isNotNull();
            assertThat(r.items()).isNotEmpty().allSatisfy(i -> {
                assertThat(i.type()).isNotNull();
                assertThat(i.text()).isNotBlank();
            });
        });
    }
}
