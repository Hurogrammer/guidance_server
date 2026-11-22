package esum.escm.guidance_server.menu;

import esum.escm.guidance_server.repositories.PtMenuAmnRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class MenuScope {
    private final PtMenuAmnRepository menus;

    public MenuScope(PtMenuAmnRepository menus) {
        this.menus = menus;
    }

    static String normalizeUserType(String value) {
        if (value == null) return null;
        if (value.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a user type");
        return value.trim();
    }

    public String requireId(String id, String userType, boolean lock) {
        if (id == null || id.isBlank() || id.length() > 20 || id.startsWith("99:")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a valid menu ID");
        }
        String type = normalizeUserType(userType);
        var menu = lock ? menus.lockScopedId(id, type) : menus.findScopedId(id, type);
        return menu.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Menu not found"));
    }
}
