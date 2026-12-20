package br.isgh.logtomcat.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class TokenCipherTest {
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void idaEVolta() {
        TokenCipher c = new TokenCipher(KEY);
        assertThat(c.decrypt(c.encrypt("segredo-ç"))).isEqualTo("segredo-ç");
    }

    @Test
    void cifrasDiferentesParaMesmoTexto() {
        TokenCipher c = new TokenCipher(KEY);
        assertThat(c.encrypt("x")).isNotEqualTo(c.encrypt("x"));
    }

    @Test
    void textoAdulteradoFalha() {
        TokenCipher c = new TokenCipher(KEY);
        byte[] raw = Base64.getDecoder().decode(c.encrypt("x"));
        raw[raw.length - 1] ^= 1;
        String adulterado = Base64.getEncoder().encodeToString(raw);
        assertThatThrownBy(() -> c.decrypt(adulterado)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void chaveAusenteOuInvalidaFalhaNaInicializacao() {
        assertThatThrownBy(() -> new TokenCipher("")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LOGSMONITOR_SECRET_KEY");
        assertThatThrownBy(() -> new TokenCipher(Base64.getEncoder().encodeToString(new byte[16])))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> new TokenCipher("%%%")).isInstanceOf(IllegalStateException.class);
    }
}
