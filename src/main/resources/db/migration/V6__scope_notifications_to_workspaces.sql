-- Notifications may contain task titles and deep links. Scope them to the task workspace
-- so a removed member cannot continue reading notifications from a workspace they left.
ALTER TABLE notifications
    ADD COLUMN IF NOT EXISTS workspace_id BIGINT REFERENCES workspaces(id) ON DELETE CASCADE;

-- Adopt notifications created by older TaskFlow versions. All legacy notification producers
-- attached a task link; rows that cannot be tied to a task are discarded rather than exposed
-- without a verifiable workspace access check.
UPDATE notifications n
SET workspace_id = p.workspace_id
FROM tasks t
JOIN projects p ON p.id = t.project_id
WHERE n.workspace_id IS NULL
  AND n.link ~ '^/app[?]task=[0-9]+$'
  AND split_part(n.link, '=', 2)::BIGINT = t.id;

DELETE FROM notifications WHERE workspace_id IS NULL;
DELETE FROM notifications n
WHERE NOT EXISTS (
    SELECT 1 FROM workspace_members wm
    WHERE wm.workspace_id = n.workspace_id AND wm.user_id = n.user_id
);

CREATE INDEX IF NOT EXISTS idx_notifications_workspace_user
    ON notifications(workspace_id, user_id, created_at DESC);
