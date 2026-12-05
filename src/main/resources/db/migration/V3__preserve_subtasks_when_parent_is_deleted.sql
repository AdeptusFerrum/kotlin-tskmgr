-- Deleting a parent task should not cascade-delete its children.
-- Children are retained as top-level tasks instead.
ALTER TABLE tasks DROP CONSTRAINT IF EXISTS fk_tasks_parent;
ALTER TABLE tasks ADD CONSTRAINT fk_tasks_parent
    FOREIGN KEY (parent_task_id) REFERENCES tasks(id) ON DELETE SET NULL;
