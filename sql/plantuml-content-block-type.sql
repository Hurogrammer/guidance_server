-- Apply after code-content-block-type.sql before enabling PlantUML uploads.
ALTER TABLE `CONTENT BLOCKS`
    DROP CONSTRAINT CK_CONTENT_BLOCK_TYPE_CODE,
    ADD CONSTRAINT CK_CONTENT_BLOCK_TYPE_PLANTUML CHECK (TYPE IN ('text', 'image', 'video', 'file', 'code', 'plantuml'));
