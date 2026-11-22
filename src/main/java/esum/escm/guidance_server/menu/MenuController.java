package esum.escm.guidance_server.menu;

import esum.escm.guidance_server.entities.PtMenuAmn;
import esum.escm.guidance_server.repositories.PtMenuAmnRepository;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.List;

@CrossOrigin
@RestController
public class MenuController {
    private static final String ADMIN_MENU_TYPE = "99";

    private final PtMenuAmnRepository ptMenuAmnRepository;

    public MenuController(PtMenuAmnRepository ptMenuAmnRepository) {
        this.ptMenuAmnRepository = ptMenuAmnRepository;
    }

    @GetMapping({"api/menu", "api/menus"})
    public List<?> getMenu(@RequestParam(required = false) String usrTpc) {
        String userType = MenuScope.normalizeUserType(usrTpc);
        Sort sort = Sort.by("sortOrder", "menuId");
        if (userType == null) return ptMenuAmnRepository.findAll(sort);
        var menus = ptMenuAmnRepository.findByUserType(userType, sort);
        return ADMIN_MENU_TYPE.equals(userType) ? menus.stream().map(MenuController::adminMenu).toList() : menus;
    }

    @GetMapping("/api/menus/{id}")
    public Object getMenuById(@PathVariable String id, @RequestParam(required = false) String usrTpc) {
        String userType = MenuScope.normalizeUserType(usrTpc);
        var menu = ptMenuAmnRepository.findById(id)
                .filter(row -> userType == null || (row.getUserTypeCode() != null && userType.equals(row.getUserTypeCode().trim())))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Menu not found"));
        return ADMIN_MENU_TYPE.equals(userType) ? adminMenu(menu) : menu;
    }

    private static AdminMenu adminMenu(PtMenuAmn menu) {
        String parent = menu.getUpMenuId();
        String title = menu.getMenuName();
        String level = menu.getMenuLevel();
        Integer depth = level != null && level.trim().matches("[0-9]") ? Integer.valueOf(level.trim()) : null;
        return new AdminMenu(menu.getMenuId(), parent == null || parent.isBlank() ? null : parent.trim(),
                title == null || title.isBlank() ? menu.getMenuId() : title, menu.getSortOrder(), ADMIN_MENU_TYPE, depth);
    }

    public record AdminMenu(String menuId, String parentId, String title, Integer sortOrder, String userType, Integer depth) {}
}
