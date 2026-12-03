-- An external directory signed in anonymously has no bind DN (design §3.5.5): the phone
-- binds by name whenever there is one, so a DN saved with password mode none made it sign
-- in by name with no password. The templates that use such a directory get a new revision,
-- so their phones fetch the directory without the DN at their next sync.
UPDATE config_templates SET revision = revision + 1
    WHERE id IN (SELECT d.config_template_id FROM template_directories d JOIN external_directories e ON e.id = d.external_id
        WHERE e.password_mode = 'none' AND e.bind_dn <> '');
UPDATE external_directories SET bind_dn = '' WHERE password_mode = 'none' AND bind_dn <> '';
