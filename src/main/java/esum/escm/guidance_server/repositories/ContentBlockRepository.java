package esum.escm.guidance_server.repositories;

import esum.escm.guidance_server.entities.ContentBlock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ContentBlockRepository extends JpaRepository<ContentBlock, String> {
    String SELECT_METADATA = """
            SELECT ID, MENU_ID, SORT_ORDER, TYPE, BODY, FILE_NAME, CONTENT_TYPE, FILE_SIZE, CREATED_BY, ALLOW_AI,
                   LANGUAGE_CODE, IS_OPENED
            FROM `CONTENT BLOCKS`
            """;

    List<ContentBlock> findByMenuIdOrderBySortOrderAscIdAsc(String menuId);
    List<ContentBlock> findByMenuIdAndType(String menuId, String type);
    Optional<ContentBlock> findByIdAndMenuIdIsNotNull(String id);

    @Query("select block.menuId from ContentBlock block where block.id = :id and block.menuId is not null")
    Optional<String> findPublishedMenu(@Param("id") String id);

    @Query(value = SELECT_METADATA + "WHERE ID = :id AND MENU_ID = :menuId FOR UPDATE", nativeQuery = true)
    Optional<ContentBlock> lockPublishedBlock(@Param("id") String id, @Param("menuId") String menuId);

    @Query(value = SELECT_METADATA + "WHERE ID = :id AND MENU_ID IS NULL AND CREATED_BY = :admin FOR UPDATE", nativeQuery = true)
    Optional<ContentBlock> lockPendingUpload(@Param("id") String id, @Param("admin") String admin);

    @Query("select coalesce(max(block.sortOrder), 0) from ContentBlock block where block.menuId = :menuId")
    int maximumOrder(@Param("menuId") String menuId);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE `CONTENT BLOCKS` SET ALLOW_AI = :flag, LANGUAGE_CODE = :language
            WHERE TYPE = 'code' AND MENU_ID IS NOT NULL
              AND CAST(COALESCE(FILE_NAME, BODY) AS BINARY) = :reference
              AND (ALLOW_AI <> :flag OR LANGUAGE_CODE <> :language)
            """, nativeQuery = true)
    void updateLinkedAllowAi(@Param("reference") String reference, @Param("flag") int flag, @Param("language") String language);

    @Modifying(flushAutomatically = true)
    @Query("delete from ContentBlock block where block.menuId = :menuId")
    void deleteForPage(@Param("menuId") String menuId);
}
