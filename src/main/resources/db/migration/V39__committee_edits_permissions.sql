-- Committee members (and so the chairman and everyone above, by inheritance) may change permissions in
-- their society, not only look. The ceiling is unchanged: only roles and people ranked below the editor
-- (committee: residents; chairman: committee and residents), never themselves, and only codes they hold.

DELETE FROM role_permission
WHERE role_id = (SELECT id FROM role WHERE code = 'SECRETARY')
  AND permission_id = (SELECT id FROM permission WHERE code = 'SOCIETY.PERMISSION.UPDATE');

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'SOCIETY.PERMISSION.UPDATE'
WHERE r.code = 'COMMITTEE'
ON CONFLICT DO NOTHING;

UPDATE permission SET description = 'Change what lower roles and people may do in the society (committee and above)'
WHERE code = 'SOCIETY.PERMISSION.UPDATE';
