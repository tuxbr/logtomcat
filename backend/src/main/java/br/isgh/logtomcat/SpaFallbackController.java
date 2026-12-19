package br.isgh.logtomcat;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serve o index.html do Angular para as rotas do SPA (sem extensao e fora de /api).
 * Arquivos estaticos (com extensao) e /api/** nao casam e seguem o fluxo normal (recurso ou 404).
 */
@Controller
public class SpaFallbackController {

    // Ate 5 segmentos, nenhum com ponto; o primeiro nao pode ser "api".
    @GetMapping({
        "/{a:^(?!api$)[^.]*}",
        "/{a:^(?!api$)[^.]*}/{b:[^.]*}",
        "/{a:^(?!api$)[^.]*}/{b:[^.]*}/{c:[^.]*}",
        "/{a:^(?!api$)[^.]*}/{b:[^.]*}/{c:[^.]*}/{d:[^.]*}",
        "/{a:^(?!api$)[^.]*}/{b:[^.]*}/{c:[^.]*}/{d:[^.]*}/{e:[^.]*}"})
    public String index() {
        return "forward:/index.html";
    }
}
