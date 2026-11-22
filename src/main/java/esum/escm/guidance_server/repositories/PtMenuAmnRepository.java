package esum.escm.guidance_server.repositories;

import esum.escm.guidance_server.entities.PtMenuAmn;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

@Repository
public interface PtMenuAmnRepository extends JpaRepository<PtMenuAmn, String> {
    @Query("select menu from PtMenuAmn menu where trim(menu.userTypeCode) = :userType")
    List<PtMenuAmn> findByUserType(@Param("userType") String userType, Sort sort);

    @Query("""
            select menu.menuId from PtMenuAmn menu
            where menu.menuId = :id and (:userType is null or trim(menu.userTypeCode) = :userType)
            """)
    Optional<String> findScopedId(@Param("id") String id, @Param("userType") String userType);

    @Query(value = """
            SELECT MENU_ID FROM PT_MENU_AMN
            WHERE MENU_ID = :id AND (:userType IS NULL OR TRIM(USR_TPC) = :userType) FOR UPDATE
            """, nativeQuery = true)
    Optional<String> lockScopedId(@Param("id") String id, @Param("userType") String userType);
}
