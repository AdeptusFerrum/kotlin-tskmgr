-- TaskFlow v2 baseline. Safe for databases created by the earlier TaskFlow version.
CREATE TABLE IF NOT EXISTS users (
    id BIGSERIAL PRIMARY KEY,
    login VARCHAR(32) NOT NULL UNIQUE,
    password_hash VARCHAR(60) NOT NULL,
    role VARCHAR(5) NOT NULL DEFAULT 'USER'
);
ALTER TABLE users ADD COLUMN IF NOT EXISTS role VARCHAR(5) NOT NULL DEFAULT 'USER';

CREATE TABLE IF NOT EXISTS tasks (
    id BIGSERIAL PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    description VARCHAR(2000) NOT NULL DEFAULT '',
    status VARCHAR(11) NOT NULL DEFAULT 'TODO'
);

CREATE TABLE IF NOT EXISTS workspaces (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    owner_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE TABLE IF NOT EXISTS workspace_members (
    workspace_id BIGINT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    member_role VARCHAR(16) NOT NULL DEFAULT 'MEMBER',
    joined_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (workspace_id, user_id)
);
CREATE TABLE IF NOT EXISTS projects (
    id BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(1000) NOT NULL DEFAULT '',
    created_by BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (workspace_id, name)
);

ALTER TABLE tasks ADD COLUMN IF NOT EXISTS project_id BIGINT;
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS created_by BIGINT;
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS assignee_id BIGINT;
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS priority VARCHAR(10) NOT NULL DEFAULT 'NORMAL';
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS start_date DATE;
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS due_date DATE;
ALTER TABLE tasks ALTER COLUMN description TYPE VARCHAR(2000);
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS parent_task_id BIGINT;
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS estimate_minutes INTEGER;
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
ALTER TABLE tasks ADD COLUMN IF NOT EXISTS completed_at TIMESTAMPTZ;

-- Every existing account gets a private workspace and a default project.
DO $$
DECLARE u RECORD; w_id BIGINT; p_id BIGINT;
BEGIN
    FOR u IN SELECT id, login FROM users LOOP
        IF NOT EXISTS (SELECT 1 FROM workspace_members wm WHERE wm.user_id = u.id) THEN
            INSERT INTO workspaces(name, owner_id) VALUES (u.login || chr(39) || 's workspace', u.id) RETURNING id INTO w_id;
            INSERT INTO workspace_members(workspace_id, user_id, member_role) VALUES (w_id, u.id, 'OWNER');
            INSERT INTO projects(workspace_id, name, description, created_by)
                VALUES (w_id, 'Personal', 'Personal task board', u.id) RETURNING id INTO p_id;
        END IF;
    END LOOP;
END $$;

-- Existing unscoped tasks are moved into the first account's default project, if one exists.
DO $$
DECLARE first_user BIGINT; default_project BIGINT;
BEGIN
    SELECT id INTO first_user FROM users ORDER BY id LIMIT 1;
    IF first_user IS NOT NULL AND EXISTS (SELECT 1 FROM tasks WHERE project_id IS NULL) THEN
        SELECT p.id INTO default_project
          FROM projects p JOIN workspace_members wm ON wm.workspace_id = p.workspace_id
         WHERE wm.user_id = first_user ORDER BY p.id LIMIT 1;
        UPDATE tasks SET project_id = default_project, created_by = first_user
         WHERE project_id IS NULL AND default_project IS NOT NULL;
    END IF;
END $$;

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_tasks_project') THEN
        ALTER TABLE tasks ADD CONSTRAINT fk_tasks_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_tasks_creator') THEN
        ALTER TABLE tasks ADD CONSTRAINT fk_tasks_creator FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE SET NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_tasks_assignee') THEN
        ALTER TABLE tasks ADD CONSTRAINT fk_tasks_assignee FOREIGN KEY (assignee_id) REFERENCES users(id) ON DELETE SET NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_tasks_parent') THEN
        ALTER TABLE tasks ADD CONSTRAINT fk_tasks_parent FOREIGN KEY (parent_task_id) REFERENCES tasks(id) ON DELETE CASCADE;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_workspace_members_user ON workspace_members(user_id, workspace_id);
CREATE INDEX IF NOT EXISTS idx_projects_workspace ON projects(workspace_id, archived);
CREATE INDEX IF NOT EXISTS idx_tasks_project_status ON tasks(project_id, status, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_tasks_assignee_due ON tasks(assignee_id, due_date);
CREATE INDEX IF NOT EXISTS idx_tasks_creator ON tasks(created_by);
