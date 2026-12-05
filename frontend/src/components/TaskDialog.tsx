import { useMemo, useState, type FormEvent } from 'react'
import { AlertTriangle, Check, LoaderCircle, Trash2, X } from 'lucide-react'
import type { Project, Task, TaskPayload, TaskPriority, TaskStatus, WorkspaceMember } from '../types'

interface TaskDialogProps {
  task?: Task | null
  projects: Project[]
  members: WorkspaceMember[]
  tasks: Task[]
  defaultProjectId?: number
  onClose: () => void
  onSave: (payload: TaskPayload) => Promise<void>
  onDelete?: () => Promise<void>
}

export default function TaskDialog({ task, projects, members, tasks, defaultProjectId, onClose, onSave, onDelete }: TaskDialogProps) {
  const [title, setTitle] = useState(task?.title ?? '')
  const [description, setDescription] = useState(task?.description ?? '')
  const [status, setStatus] = useState<TaskStatus>(task?.status ?? 'TODO')
  const [priority, setPriority] = useState<TaskPriority>(task?.priority ?? 'NORMAL')
  const [projectId, setProjectId] = useState<number>(task?.projectId ?? defaultProjectId ?? projects[0]?.id ?? 0)
  const [startDate, setStartDate] = useState(task?.startDate ?? '')
  const [dueDate, setDueDate] = useState(task?.dueDate ?? '')
  const [assigneeId, setAssigneeId] = useState(task?.assigneeId ? String(task.assigneeId) : '')
  const [parentTaskId, setParentTaskId] = useState(task?.parentTaskId ? String(task.parentTaskId) : '')
  const [estimate, setEstimate] = useState(task?.estimateMinutes ? String(task.estimateMinutes) : '')
  const [labels, setLabels] = useState((task?.labels ?? []).join(', '))
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [confirmDelete, setConfirmDelete] = useState(false)

  const parentCandidates = useMemo(() => tasks.filter((item) => item.projectId === projectId && item.id !== task?.id && item.parentTaskId === null), [tasks, projectId, task?.id])

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    if (!projectId) { setError('Create or select a project first.'); return }
    if (startDate && dueDate && startDate > dueDate) { setError('Start date cannot be after the due date.'); return }
    setBusy(true)
    try {
      await onSave({
        title: title.trim(), description: description.trim(), status, priority,
        projectId, startDate: startDate || null, dueDate: dueDate || null,
        assigneeId: assigneeId ? Number(assigneeId) : null,
        parentTaskId: parentTaskId ? Number(parentTaskId) : null,
        estimateMinutes: estimate ? Number(estimate) : null,
        labels: labels.split(',').map((value) => value.trim()).filter(Boolean),
      })
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not save this task.')
      setBusy(false)
    }
  }

  async function remove() {
    if (!onDelete) return
    setBusy(true); setError('')
    try { await onDelete() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not delete this task.'); setBusy(false); setConfirmDelete(false) }
  }

  return (
    <div className="modal-backdrop" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget && !busy) onClose() }}>
      <section className="task-modal task-modal-wide" role="dialog" aria-modal="true" aria-labelledby="task-dialog-title">
        <div className="modal-heading">
          <div><span className="eyebrow">{task ? `TASK #${task.id}` : 'PLAN SOMETHING'}</span><h2 id="task-dialog-title">{task ? 'Edit task' : 'Create a task'}</h2></div>
          <button type="button" className="icon-button" onClick={onClose} disabled={busy} aria-label="Close"><X size={19} /></button>
        </div>
        {!confirmDelete ? (
          <form onSubmit={submit}>
            <label className="form-label" htmlFor="task-title">Task name <span className="required-mark">*</span></label>
            <input id="task-title" className="text-input" value={title} onChange={(event) => setTitle(event.target.value)} placeholder="What needs to get done?" maxLength={200} required autoFocus />
            <label className="form-label" htmlFor="task-description">Description</label>
            <textarea id="task-description" className="text-input textarea" value={description} onChange={(event) => setDescription(event.target.value)} placeholder="Add context, acceptance criteria or useful links..." maxLength={2000} rows={3} />
            <div className="form-grid-2">
              <div><label className="form-label" htmlFor="task-project">Project</label><select id="task-project" className="text-input" value={projectId} disabled={Boolean(task)} onChange={(event) => { setProjectId(Number(event.target.value)); setParentTaskId('') }}>{projects.filter((project) => !project.archived).map((project) => <option key={project.id} value={project.id}>{project.name}</option>)}</select></div>
              <div><label className="form-label" htmlFor="task-assignee">Assignee</label><select id="task-assignee" className="text-input" value={assigneeId} onChange={(event) => setAssigneeId(event.target.value)}><option value="">Unassigned</option>{members.map((member) => <option key={member.userId} value={member.userId}>{member.login}</option>)}</select></div>
              <div><label className="form-label" htmlFor="task-status">Status</label><select id="task-status" className="text-input" value={status} onChange={(event) => setStatus(event.target.value as TaskStatus)}><option value="TODO">To do</option><option value="IN_PROGRESS">In progress</option><option value="DONE">Completed</option></select></div>
              <div><label className="form-label" htmlFor="task-priority">Priority</label><select id="task-priority" className="text-input" value={priority} onChange={(event) => setPriority(event.target.value as TaskPriority)}><option value="LOW">Low</option><option value="NORMAL">Normal</option><option value="HIGH">High</option><option value="URGENT">Urgent</option></select></div>
              <div><label className="form-label" htmlFor="task-start">Start date</label><input id="task-start" className="text-input" type="date" value={startDate} onChange={(event) => setStartDate(event.target.value)} /></div>
              <div><label className="form-label" htmlFor="task-due">Due date</label><input id="task-due" className="text-input" type="date" value={dueDate} min={startDate || undefined} onChange={(event) => setDueDate(event.target.value)} /></div>
              <div><label className="form-label" htmlFor="task-estimate">Estimate (minutes)</label><input id="task-estimate" className="text-input" type="number" min="1" max="100000" value={estimate} onChange={(event) => setEstimate(event.target.value)} placeholder="e.g. 120" /></div>
              <div><label className="form-label" htmlFor="task-parent">Parent task</label><select id="task-parent" className="text-input" value={parentTaskId} onChange={(event) => setParentTaskId(event.target.value)}><option value="">No parent</option>{parentCandidates.map((item) => <option key={item.id} value={item.id}>{item.title}</option>)}</select></div>
            </div>
            <label className="form-label" htmlFor="task-labels">Labels <span className="optional-mark">Comma-separated, up to 10</span></label>
            <input id="task-labels" className="text-input" value={labels} onChange={(event) => setLabels(event.target.value)} placeholder="backend, urgent, research" />
            {error && <div className="form-error"><AlertTriangle size={15} />{error}</div>}
            <div className="modal-actions">
              {task && onDelete && <button type="button" className="button button-danger-ghost" disabled={busy} onClick={() => setConfirmDelete(true)}><Trash2 size={16} /> Delete task</button>}
              <span className="action-spacer" />
              <button type="button" className="button button-secondary" onClick={onClose} disabled={busy}>Cancel</button>
              <button type="submit" className="button button-primary" disabled={busy || !title.trim() || !projectId}>{busy ? <LoaderCircle className="spin" size={16} /> : <Check size={16} />}{task ? 'Save changes' : 'Create task'}</button>
            </div>
          </form>
        ) : (
          <div className="delete-confirmation"><div className="delete-warning-icon"><AlertTriangle size={24} /></div><h3>Delete this task?</h3><p>“{task?.title}” will be deleted. Its subtasks will be preserved as top-level tasks; comments, checklist items, dependencies and attachments will be removed. This cannot be undone.</p>
            {error && <div className="form-error">{error}</div>}
            <div className="modal-actions confirm-actions"><button type="button" className="button button-secondary" onClick={() => setConfirmDelete(false)} disabled={busy}>Keep task</button><button type="button" className="button button-danger" onClick={remove} disabled={busy}>{busy ? <LoaderCircle className="spin" size={16} /> : <Trash2 size={16} />}Delete task</button></div>
          </div>
        )}
      </section>
    </div>
  )
}
