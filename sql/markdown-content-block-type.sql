-- Apply after plantuml-content-block-type.sql before enabling Markdown uploads.
ALTER TABLE `CONTENT BLOCKS`
    DROP CONSTRAINT CK_CONTENT_BLOCK_TYPE_CODE,
    ADD CONSTRAINT CK_CONTENT_BLOCK_TYPE_CODE CHECK (TYPE IN ('text', 'image', 'video', 'file', 'code', 'plantuml', 'markdown'));
