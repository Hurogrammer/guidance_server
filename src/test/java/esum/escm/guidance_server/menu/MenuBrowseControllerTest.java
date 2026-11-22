package esum.escm.guidance_server.menu;

import esum.escm.guidance_server.entities.PtMenuAmn;
import esum.escm.guidance_server.repositories.PtMenuAmnRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MenuBrowseControllerTest {
    private PtMenuAmnRepository menus;
    private UserTypeService types;
    private MockMvc mvc;

    @BeforeEach void setUp() {
        menus = mock(PtMenuAmnRepository.class);
        types = mock(UserTypeService.class);
        mvc = MockMvcBuilders.standaloneSetup(new MenuController(menus), new UserTypeController(types)).build();
    }

    @Test void listsAllUserTypeCodesAndNamesWithoutLogin() throws Exception {
        when(types.list()).thenReturn(List.of(new UserTypeService.UserType("01", "Suppliers"), new UserTypeService.UserType("02", "Customers")));
        mvc.perform(get("/api/user-types")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("01")).andExpect(jsonPath("$[1].name").value("Customers"));
        verifyNoInteractions(menus);
    }

    @Test void bothMenuAliasesFilterByTheExactStringCode() throws Exception {
        var menu = new PtMenuAmn();
        menu.setMenuId("root"); menu.setMenuName("SCM"); menu.setUserTypeCode("01");
        when(menus.findByUserType("01", Sort.by("sortOrder", "menuId"))).thenReturn(List.of(menu));
        for (String path : List.of("/api/menu", "/api/menus")) {
            mvc.perform(get(path).param("usrTpc", "01")).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].userTypeCode").value("01"));
        }
        verify(menus, times(2)).findByUserType("01", Sort.by("sortOrder", "menuId"));
        verify(menus, never()).findAll(any(Sort.class));
    }

    @Test void emptyFilterIsRejectedAndUnknownFilterReturnsNoMenus() throws Exception {
        mvc.perform(get("/api/menu").param("usrTpc", " ")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/menu").param("usrTpc", "missing")).andExpect(status().isOk()).andExpect(content().json("[]"));
        verify(menus, never()).findAll(any(Sort.class));
    }

    @Test void preservesUnfilteredReadCompatibilityForExistingApiClients() throws Exception {
        mvc.perform(get("/api/menu")).andExpect(status().isOk());
        verify(menus).findAll(Sort.by("sortOrder", "menuId"));
    }

    @Test void oldDocumentLinksCanResolveTheirUserType() throws Exception {
        var menu = new PtMenuAmn();
        menu.setMenuId("existing"); menu.setUserTypeCode("02");
        when(menus.findById("existing")).thenReturn(Optional.of(menu));
        mvc.perform(get("/api/menus/existing")).andExpect(status().isOk()).andExpect(jsonPath("$.userTypeCode").value("02"));
        mvc.perform(get("/api/menus/missing")).andExpect(status().isNotFound());
    }

    @Test void adminTypeUsesPtRowsAndReturnsTheStoredHierarchy() throws Exception {
        var root = admin("ADMIN01000000", "0", "Admin SCM", " ", 3);
        var section = admin("ADMIN01001000", "1", "Admin tasks", "ADMIN01000000", 5);
        var page = admin("ADMIN01001001", "2", null, "ADMIN01001000", 8);
        var customLink = admin("ADMIN01002001", "2", "Custom link", "ADMIN01001000", 10);
        when(menus.findByUserType("99", Sort.by("sortOrder", "menuId"))).thenReturn(List.of(root, section, page, customLink));
        for (String path : List.of("/api/menu", "/api/menus")) {
            mvc.perform(get(path).param("usrTpc", " 99 ")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(4))
                    .andExpect(jsonPath("$[0].menuId").value("ADMIN01000000"))
                    .andExpect(jsonPath("$[0].parentId").isEmpty())
                    .andExpect(jsonPath("$[0].userType").value("99"))
                    .andExpect(jsonPath("$[1].parentId").value("ADMIN01000000"))
                    .andExpect(jsonPath("$[1].depth").value(1))
                    .andExpect(jsonPath("$[2].title").value("ADMIN01001001"))
                    .andExpect(jsonPath("$[2].parentId").value("ADMIN01001000"))
                    .andExpect(jsonPath("$[2].sortOrder").value(8))
                    .andExpect(jsonPath("$[3].parentId").value("ADMIN01001000"));
        }
        verify(menus, times(2)).findByUserType("99", Sort.by("sortOrder", "menuId"));
        verifyNoMoreInteractions(menus);
    }

    @Test void emptyAdminTypeReturnsAnEmptyList() throws Exception {
        mvc.perform(get("/api/menu").param("usrTpc", "99"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        verify(menus).findByUserType("99", Sort.by("sortOrder", "menuId"));
        verifyNoMoreInteractions(menus);
    }

    @Test void explicitType99CannotResolveAnOrdinaryMenu() throws Exception {
        var existing = new PtMenuAmn();
        existing.setMenuId("01000000"); existing.setUserTypeCode("01");
        when(menus.findById("01000000")).thenReturn(Optional.of(existing));
        mvc.perform(get("/api/menus/01000000").param("usrTpc", "99"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/menus/01000000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userTypeCode").value("01"));
        mvc.perform(get("/api/menus/missing").param("usrTpc", "99")).andExpect(status().isNotFound());
        mvc.perform(get("/api/menus/01000000").param("usrTpc", " ")).andExpect(status().isBadRequest());
    }

    @Test void directAdminLinksUseTheSameParentAndTypeAsTheList() throws Exception {
        when(menus.findById("ADMIN01001001")).thenReturn(Optional.of(admin("ADMIN01001001", "2", "Admin only", "ADMIN01001000", 7)));
        mvc.perform(get("/api/menus/ADMIN01001001").param("usrTpc", "99")).andExpect(status().isOk())
                .andExpect(jsonPath("$.userType").value("99"))
                .andExpect(jsonPath("$.parentId").value("ADMIN01001000"));
        mvc.perform(get("/api/menus/ADMIN01001001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.userTypeCode").value("99"))
                .andExpect(jsonPath("$.upMenuId").value("ADMIN01001000"));
        mvc.perform(get("/api/menus/ADMIN01001001").param("usrTpc", "01")).andExpect(status().isNotFound());
    }

    private PtMenuAmn admin(String id, String level, String title, String parent, int order) {
        var menu = new PtMenuAmn();
        menu.setMenuId(id);
        menu.setMenuLevel(level);
        menu.setMenuName(title);
        menu.setUpMenuId(parent);
        menu.setSortOrder(order);
        menu.setUserTypeCode("99");
        return menu;
    }
}
