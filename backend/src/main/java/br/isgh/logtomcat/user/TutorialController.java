package br.isgh.logtomcat.user;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tutorial do primeiro acesso: registra quem ja viu, para nao abrir de novo sozinho. */
@RestController
public class TutorialController {
    private final UserRepository users;

    public TutorialController(UserRepository users) {
        this.users = users;
    }

    @PutMapping("/api/tutorial/seen")
    public ResponseEntity<Void> seen(Authentication auth) {
        users.markTutorialSeen(auth.getName());
        return ResponseEntity.noContent().build();
    }
}
