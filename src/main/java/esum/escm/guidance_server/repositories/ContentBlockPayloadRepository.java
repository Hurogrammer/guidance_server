package esum.escm.guidance_server.repositories;

import esum.escm.guidance_server.entities.ContentBlockPayload;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.sql.Blob;
import java.util.List;
import java.util.Optional;

public interface ContentBlockPayloadRepository extends Repository<ContentBlockPayload, String> {
    @Query("""
            select payload.data as data, block.type as type, block.fileName as fileName,
                   block.contentType as contentType, block.fileSize as fileSize
            from ContentBlockPayload payload join ContentBlock block on payload.id = block.id
            where block.id = :id and block.menuId is not null and payload.data is not null
            """)
    Optional<PublishedFile> findPublishedFile(@Param("id") String id);

    @Modifying
    @Query("update ContentBlockPayload payload set payload.data = :data where payload.id = :id")
    void storeData(@Param("id") String id, @Param("data") Blob data);

    @Modifying
    @Query(value = """
            UPDATE `CONTENT BLOCKS` target JOIN `CONTENT BLOCKS` source ON source.ID = :sourceId
            SET target.CONTENT = source.CONTENT WHERE target.ID = :targetId
            """, nativeQuery = true)
    void copyData(@Param("sourceId") String sourceId, @Param("targetId") String targetId);

    @Query(value = """
            SELECT CAST(CONTENT AS BINARY) FROM `CONTENT BLOCKS`
            WHERE ID = :id AND TYPE = 'video' AND OCTET_LENGTH(CONTENT) = :referenceBytes FOR UPDATE
            """, nativeQuery = true)
    Optional<byte[]> findVideoReference(@Param("id") String id, @Param("referenceBytes") int referenceBytes);

    @Query(value = """
            SELECT CAST(CONTENT AS BINARY) FROM `CONTENT BLOCKS`
            WHERE MENU_ID = :menuId AND TYPE = 'video' AND OCTET_LENGTH(CONTENT) = :referenceBytes FOR UPDATE
            """, nativeQuery = true)
    List<byte[]> findPageVideoReferences(@Param("menuId") String menuId, @Param("referenceBytes") int referenceBytes);

    interface PublishedFile {
        Blob getData();
        String getType();
        String getFileName();
        String getContentType();
        long getFileSize();
    }
}
