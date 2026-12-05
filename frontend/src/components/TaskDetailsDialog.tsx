import { useEffect, useMemo, useState, type FormEvent } from 'react'
import { Activity, CheckCircle2, Download, FileUp, Link2, MessageSquare, Paperclip, Plus, Trash2, X } from 'lucide-react'
import { api } from '../api'
import type { ChecklistItem, Task, TaskAttachment, TaskComment, TaskDependency, TaskStatus } from '../types'

interface Props {
  token: string
  task: Task
  tasks: Task[]
  readOnly?: boolean
  onClose: () => void
  onChanged: () => void
}

const statusName: Record<TaskStatus, string> = { TODO: 'To do', IN_PROGRESS: 'In progress', DONE: 'Done' }

export default function TaskDetailsDialog({ token, task, tasks, readOnly = false, onClose, onChanged }: Props) {
  const [comments, setComments] = useState<TaskComment[]>([])
  const [checklist, setChecklist] = useState<ChecklistItem[]>([])
  const [dependencies, setDependencies] = useState<TaskDependency[]>([])
  const [attachments, setAttachments] = useState<TaskAttachment[]>([])
  const [comment, setComment] = useState('')
  const [checkText, setCheckText] = useState('')
  const [dependsOn, setDependsOn] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function load() {
    try {
      const [nextComments, nextChecklist, nextDependencies, nextAttachments] = await Promise.all([
        api.comments(token, task.id), api.checklist(token, task.id), api.dependencies(token, task.id), api.attachments(token, task.id),
      ])
      setComments(nextComments); setChecklist(nextChecklist); setDependencies(nextDependencies); setAttachments(nextAttachments)
    } catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not load task details.') }
  }
  useEffect(() => { void load() }, [task.id])

  const availableDependencies = useMemo(() => tasks.filter((candidate) => candidate.projectId === task.projectId && candidate.id !== task.id && !dependencies.some((item) => item.dependsOnTaskId === candidate.id)), [tasks, task.id, task.projectId, dependencies])
  const completedChecks = checklist.filter((item) => item.done).length
  const subtasks = tasks.filter((candidate) => candidate.parentTaskId === task.id)

  async function submitComment(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!comment.trim()) return
    setBusy(true); setError('')
    try { await api.addComment(token, task.id, comment.trim()); setComment(''); await load(); onChanged() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not add comment.') }
    finally { setBusy(false) }
  }
  async function addCheck(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!checkText.trim()) return
    setBusy(true); setError('')
    try { await api.addChecklistItem(token, task.id, checkText.trim()); setCheckText(''); await load(); onChanged() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not add checklist item.') }
    finally { setBusy(false) }
  }
  async function toggleCheck(item: ChecklistItem) {
    setError('')
    try { await api.updateChecklistItem(token, task.id, item.id, !item.done); await load(); onChanged() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not update checklist.') }
  }
  async function addDependency(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!dependsOn) return
    setBusy(true); setError('')
    try { await api.addDependency(token, task.id, Number(dependsOn)); setDependsOn(''); await load(); onChanged() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not add dependency.') }
    finally { setBusy(false) }
  }
  async function removeDependency(id: number) {
    setError('')
    try { await api.removeDependency(token, task.id, id); await load(); onChanged() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not remove dependency.') }
  }
  async function upload(file?: File) {
    if (!file) return
    setBusy(true); setError('')
    try { await api.uploadAttachment(token, task.id, file); await load(); onChanged() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not upload file.') }
    finally { setBusy(false) }
  }
  async function removeAttachment(id: number) {
    setError('')
    try { await api.deleteAttachment(token, task.id, id); await load(); onChanged() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not delete attachment.') }
  }

  return (
    <div className="modal-backdrop" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget && !busy) onClose() }}>
      <section className="task-modal details-modal" role="dialog" aria-modal="true" aria-labelledby="task-details-title">
        <div className="modal-heading"><div><span className="eyebrow">TASK #{task.id} · {task.priority}</span><h2 id="task-details-title">{task.title}</h2><p className="detail-description">{task.description || 'No description provided.'}</p></div><button type="button" className="icon-button" onClick={onClose} aria-label="Close"><X size={19} /></button></div>
        <div className="detail-meta-row"><span className={`status-badge ${task.status.toLowerCase()}`}>{statusName[task.status]}</span><span>Start: {task.startDate || '—'}</span><span>Due: {task.dueDate || '—'}</span><span>Estimate: {task.estimateMinutes ? `${task.estimateMinutes} min` : '—'}</span></div>
        {error && <div className="form-error">{error}</div>}
        <div className="details-grid">
          <section className="detail-section">
            <div className="detail-section-heading"><h3><CheckCircle2 size={16}/> Subtasks</h3><span>{subtasks.length}</span></div>
            <div className="detail-list">{subtasks.length ? subtasks.map((item) => <div className="subtask-row" key={item.id}><span className={`status-badge ${item.status.toLowerCase()}`}>{statusName[item.status]}</span><strong>{item.title}</strong></div>) : <p className="muted-note">No subtasks linked to this task.</p>}</div>
          </section>
          <section className="detail-section">
            <div className="detail-section-heading"><h3><MessageSquare size={16}/> Discussion</h3><span>{comments.length}</span></div>
            <div className="detail-list">{comments.length ? comments.map((item) => <article className="comment-item" key={item.id}><div className="comment-avatar">{item.authorLogin.slice(0, 1).toUpperCase()}</div><div><div className="comment-meta"><strong>{item.authorLogin}</strong><time>{new Date(item.createdAt).toLocaleString()}</time></div><p>{item.content}</p></div></article>) : <p className="muted-note">No comments yet. Start the conversation.</p>}</div>
            {!readOnly && <form className="inline-form" onSubmit={submitComment}><textarea className="text-input textarea compact-textarea" value={comment} onChange={(event) => setComment(event.target.value)} placeholder="Write a comment..." maxLength={4000} rows={2}/><button className="button button-primary" disabled={busy || !comment.trim()}><Plus size={15}/> Comment</button></form>}
          </section>
          <section className="detail-section">
            <div className="detail-section-heading"><h3><CheckCircle2 size={16}/> Checklist</h3><span>{completedChecks}/{checklist.length}</span></div>
            {checklist.length > 0 && <div className="check-progress"><span style={{ width: `${checklist.length ? completedChecks / checklist.length * 100 : 0}%` }}/></div>}
            <div className="detail-list checklist-list">{checklist.map((item) => <label key={item.id} className={`checklist-row ${item.done ? 'is-done' : ''}`}><input type="checkbox" checked={item.done} disabled={readOnly} onChange={() => void toggleCheck(item)}/><span>{item.text}</span></label>)}{!checklist.length && <p className="muted-note">Break this task into smaller steps.</p>}</div>
            {!readOnly && <form className="inline-form inline-form-row" onSubmit={addCheck}><input className="text-input" value={checkText} onChange={(event) => setCheckText(event.target.value)} placeholder="Add checklist item" maxLength={300}/><button className="button button-secondary" disabled={busy || !checkText.trim()}><Plus size={15}/> Add</button></form>}
          </section>
          <section className="detail-section">
            <div className="detail-section-heading"><h3><Link2 size={16}/> Dependencies</h3><span>{dependencies.length}</span></div>
            <div className="detail-list">{dependencies.map((item) => <div className="dependency-row" key={item.dependsOnTaskId}><div><strong>{item.dependsOnTitle}</strong><small>{statusName[item.dependsOnStatus]}</small></div>{!readOnly && <button className="icon-button" aria-label="Remove dependency" onClick={() => void removeDependency(item.dependsOnTaskId)}><Trash2 size={15}/></button>}</div>)}{!dependencies.length && <p className="muted-note">No blockers or dependencies.</p>}</div>
            {!readOnly && <form className="inline-form inline-form-row" onSubmit={addDependency}><select className="text-input" value={dependsOn} onChange={(event) => setDependsOn(event.target.value)}><option value="">Select a task...</option>{availableDependencies.map((candidate) => <option key={candidate.id} value={candidate.id}>{candidate.title}</option>)}</select><button className="button button-secondary" disabled={busy || !dependsOn}><Plus size={15}/> Link</button></form>}
          </section>
          <section className="detail-section">
            <div className="detail-section-heading"><h3><Paperclip size={16}/> Attachments</h3><span>{attachments.length}</span></div>
            <div className="detail-list">{attachments.map((item) => <div className="attachment-row" key={item.id}><div><strong>{item.originalName}</strong><small>{(item.sizeBytes / 1024).toFixed(1)} KB · {new Date(item.createdAt).toLocaleDateString()}</small></div><button className="icon-button" title="Download" onClick={() => void api.downloadAttachment(token, task.id, item.id, item.originalName)}><Download size={15}/></button>{!readOnly && <button className="icon-button" title="Delete" onClick={() => void removeAttachment(item.id)}><Trash2 size={15}/></button>}</div>)}{!attachments.length && <p className="muted-note">Attach a brief, image or reference file (up to 10 MB).</p>}</div>
            {!readOnly && <label className="button button-secondary upload-button"><FileUp size={15}/> Upload file<input type="file" hidden disabled={busy} onChange={(event) => { void upload(event.target.files?.[0]); event.currentTarget.value = '' }}/></label>}
          </section>
        </div>
        <div className="modal-actions"><span className="muted-note"><Activity size={14}/> Changes are recorded in workspace activity.</span><span className="action-spacer"/><button type="button" className="button button-secondary" onClick={onClose}>Close</button></div>
      </section>
    </div>
  )
}
