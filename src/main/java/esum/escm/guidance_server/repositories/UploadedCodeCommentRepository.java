package esum.escm.guidance_server.repositories;

import esum.escm.guidance_server.entities.PageCodeCommentKey;
import esum.escm.guidance_server.entities.UploadedCodeComment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface UploadedCodeCommentRepository extends JpaRepository<UploadedCodeComment, PageCodeCommentKey> {
    @Query("select comment from UploadedCodeComment comment where comment.id.menuId = :menuId")
    List<UploadedCodeComment> findForPage(@Param("menuId") String menuId);

    @Modifying(flushAutomatically = true)
    @Query("delete from UploadedCodeComment comment where comment.id.menuId = :menuId")
    void deleteForPage(@Param("menuId") String menuId);
}
