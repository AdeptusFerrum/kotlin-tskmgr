import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react'
import {
  Activity, AlertCircle, ArrowDown, ArrowLeft, ArrowRight, Bell, CalendarDays, Check, Copy,
  CheckCircle2, CheckSquare, ChevronDown, ClipboardList, Clock3, FileText, FolderKanban,
  LayoutDashboard, LogOut, Menu, Moon, Plus, Search, Settings2, ShieldCheck, Sun,
  Users, X, Zap,
} from 'lucide-react'
import { api, ApiError, storedToken, storeToken, taskPayload } from './api'
import AuthScreen from './components/AuthScreen'
import TaskDialog from './components/TaskDialog'
import TaskDetailsDialog from './components/TaskDetailsDialog'
import type {
  AuditEntry, Project, Task, TaskAnalytics, TaskPayload, TaskPriority,
  TaskStatus, User, UserNotification, Workspace, WorkspaceMember, WorkspaceInvitation,
} from './types'

type Page = 'overview' | 'tasks' | 'calendar' | 'timeline' | 'analytics' | 'activity' | 'members'
const columns: { status: TaskStatus; label: string; caption: string }[] = [
  { status: 'TODO', label: 'To do', caption: 'Ready to start' },
  { status: 'IN_PROGRESS', label: 'In progress', caption: 'Currently moving' },
  { status: 'DONE', label: 'Completed', caption: 'Nicely done' },
]
const statusLabel: Record<TaskStatus, string> = { TODO: 'To do', IN_PROGRESS: 'In progress', DONE: 'Completed' }
const priorityLabel: Record<TaskPriority, string> = { LOW: 'Low', NORMAL: 'Normal', HIGH: 'High', URGENT: 'Urgent' }

function greeting(): string {
  const hour = new Date().getHours()
  return hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening'
}
function isoDate(date: Date): string { return date.toISOString().slice(0, 10) }
function startOfMonth(date: Date): Date { return new Date(date.getFullYear(), date.getMonth(), 1) }
function endOfMonth(date: Date): Date { return new Date(date.getFullYear(), date.getMonth() + 1, 0) }
function formatDate(value: string | null): string { return value ? new Date(`${value}T00:00:00`).toLocaleDateString(undefined, { month: 'short', day: 'numeric' }) : 'No due date' }
function errorMessage(error: unknown): string { return error instanceof Error ? error.message : 'Something went wrong.' }

function MetricCard({ label, value, note, icon, tone }: { label: string; value: number | string; note: string; icon: ReactNode; tone: string }) {
  return <article className="stat-card"><div className={`stat-icon ${tone}`}>{icon}</div><div className="stat-copy"><span>{label}</span><strong>{value}</strong><small>{note}</small></div></article>
}

function TaskCard({ task, onOpen, onEdit, onDrop, canEdit }: { task: Task; onOpen: () => void; onEdit: () => void; onDrop: (status: TaskStatus) => void; canEdit: boolean }) {
  const overdue = task.dueDate && task.dueDate < isoDate(new Date()) && task.status !== 'DONE'
  return <article className="task-card task-card-rich" draggable={canEdit} onDragStart={(event) => event.dataTransfer.setData('text/task-id', String(task.id))} onClick={onOpen}>
    <div className="task-card-head"><span className={`priority-mark priority-${task.priority.toLowerCase()}`}>{priorityLabel[task.priority]}</span>{canEdit && <button className="task-menu-button" type="button" onClick={(event) => { event.stopPropagation(); onEdit() }} aria-label="Edit task"><Settings2 size={15}/></button>}</div>
    <h3>{task.title}</h3>
    {task.description && <p>{task.description}</p>}
    {task.labels.length > 0 && <div className="label-list">{task.labels.map((label) => <span className="task-label" key={label}>{label}</span>)}</div>}
    <div className="task-card-foot"><span className={overdue ? 'due-date overdue' : 'due-date'}><CalendarDays size={13}/>{formatDate(task.dueDate)}</span><span className="task-assignee">{task.assigneeId ? `User #${task.assigneeId}` : 'Unassigned'}</span></div>
    {canEdit && <div className="task-quick-actions" onClick={(event) => event.stopPropagation()}>
      {task.status !== 'TODO' && <button type="button" onClick={() => onDrop(task.status === 'DONE' ? 'IN_PROGRESS' : 'TODO')} title="Move back"><ArrowLeft size={13}/></button>}
      {task.status !== 'DONE' && <button type="button" onClick={() => onDrop(task.status === 'TODO' ? 'IN_PROGRESS' : 'DONE')} title="Move forward"><ArrowRight size={13}/></button>}
    </div>}
  </article>
}

function TaskBoard({ tasks, onOpen, onEdit, onMove, onCreate, canEdit }: { tasks: Task[]; onOpen: (task: Task) => void; onEdit: (task: Task) => void; onMove: (task: Task, status: TaskStatus) => void; onCreate: (status: TaskStatus) => void; canEdit: boolean }) {
  return <div className="kanban-board kanban-board-rich">{columns.map((column) => {
    const items = tasks.filter((task) => task.status === column.status)
    return <section className="kanban-column" key={column.status} onDragOver={(event) => { if (canEdit) event.preventDefault() }} onDrop={canEdit ? (event) => { event.preventDefault(); const id = Number(event.dataTransfer.getData('text/task-id')); const task = tasks.find((item) => item.id === id); if (task) onMove(task, column.status) } : undefined}>
      <div className="column-heading"><div><span className={`column-dot ${column.status.toLowerCase()}`}/><strong>{column.label}</strong><span className="column-count">{items.length}</span></div><small>{column.caption}</small></div>
      <div className="column-cards">{items.map((task) => <TaskCard key={task.id} task={task} onOpen={() => onOpen(task)} onEdit={() => onEdit(task)} onDrop={(status) => onMove(task, status)} canEdit={canEdit}/>)}
        {canEdit && <button type="button" className="add-task-inline" onClick={() => onCreate(column.status)}><Plus size={15}/> Add a task</button>}
      </div>
    </section>
  })}</div>
}

function NotificationPanel({ items, unreadCount, loadError, onRead, onReadAll, onClose }: { items: UserNotification[]; unreadCount: number; loadError: string; onRead: (item: UserNotification) => void; onReadAll: () => void; onClose: () => void }) {
  return <div className="notification-popover"><div className="notification-heading"><div><strong>Notifications</strong><small>{unreadCount} unread</small></div><div><button type="button" className="notification-read-all" onClick={onReadAll} disabled={!unreadCount}>Mark all read</button><button type="button" className="icon-button" onClick={onClose}><X size={15}/></button></div></div>
    {loadError && <p className="muted-note notification-empty">Notifications are temporarily unavailable: {loadError}</p>}
    <div className="notification-items">{items.length ? items.map((item) => <button type="button" className={`notification-item ${item.readAt ? 'read' : ''}`} key={item.id} onClick={() => onRead(item)}><span className="notification-dot"/><span><strong>{item.title}</strong><small>{item.body}</small><time>{new Date(item.createdAt).toLocaleString()}</time></span></button>) : !loadError && <p className="muted-note notification-empty">You're all caught up.</p>}</div>
  </div>
}

export default function App() {
  const [token, setToken] = useState<string | null>(null)
  const [user, setUser] = useState<User | null>(null)
  const [booting, setBooting] = useState(true)
  const [page, setPage] = useState<Page>('overview')
  const [workspaces, setWorkspaces] = useState<Workspace[]>([])
  const [workspaceId, setWorkspaceId] = useState<number | null>(null)
  const [projects, setProjects] = useState<Project[]>([])
  const [projectId, setProjectId] = useState<number | null>(null)
  const [members, setMembers] = useState<WorkspaceMember[]>([])
  const [invitations, setInvitations] = useState<WorkspaceInvitation[]>([])
  const [tasks, setTasks] = useState<Task[]>([])
  const [hasMore, setHasMore] = useState(false)
  const [nextOffset, setNextOffset] = useState(0)
  const [scope, setScope] = useState<'mine' | 'all'>('mine')
  const [statusFilter, setStatusFilter] = useState('')
  const [priorityFilter, setPriorityFilter] = useState('')
  const [search, setSearch] = useState('')
  const [analytics, setAnalytics] = useState<TaskAnalytics | null>(null)
  const [calendarTasks, setCalendarTasks] = useState<Task[]>([])
  const [auditEntries, setAuditEntries] = useState<AuditEntry[]>([])
  const [notifications, setNotifications] = useState<UserNotification[]>([])
  const [unreadCount, setUnreadCount] = useState(0)
  const [notificationError, setNotificationError] = useState('')
  const [notificationOpen, setNotificationOpen] = useState(false)
  const [taskDialog, setTaskDialog] = useState<Task | null | undefined>(undefined)
  const [detailsTask, setDetailsTask] = useState<Task | null>(null)
  const [loading, setLoading] = useState(false)
  const [toast, setToast] = useState('')
  const [error, setError] = useState('')
  const [theme, setTheme] = useState<'light' | 'dark'>(() => window.localStorage.getItem('taskflow.theme') === 'dark' ? 'dark' : 'light')
  const [mobileNavOpen, setMobileNavOpen] = useState(false)
  const [workspaceName, setWorkspaceName] = useState('')
  const [projectName, setProjectName] = useState('')
  const [projectDescription, setProjectDescription] = useState('')
  const [memberLogin, setMemberLogin] = useState('')
  const [memberRole, setMemberRole] = useState('MEMBER')
  const [invitationRole, setInvitationRole] = useState('MEMBER')
  const [invitationBusy, setInvitationBusy] = useState(false)
  const [memberBusy, setMemberBusy] = useState(false)
  const [calendarMonth, setCalendarMonth] = useState(() => startOfMonth(new Date()))
  const invitationToken = useMemo(() => new URLSearchParams(window.location.hash.replace(/^#/, '')).get('invite'), [])
  const invitationProcessed = useRef(false)

  const activeWorkspace = workspaces.find((item) => item.id === workspaceId) ?? null
  const canManageWorkspace = activeWorkspace?.memberRole === 'OWNER' || activeWorkspace?.memberRole === 'MANAGER'
  const canEditTasks = activeWorkspace?.memberRole !== 'VIEWER'

  const notify = useCallback((message: string) => { setToast(message); setError('') }, [])

  const loadWorkspaces = useCallback(async (activeToken: string, preferredId?: number) => {
    const result = await api.workspaces(activeToken)
    setWorkspaces(result)
    if (!result.length) { setWorkspaceId(null); setProjects([]); setProjectId(null); return }
    const next = result.find((item) => item.id === preferredId) ?? result.find((item) => item.id === workspaceId) ?? result[0]
    setWorkspaceId(next.id)
  }, [workspaceId])

  const loadProjects = useCallback(async (activeToken: string, id: number) => {
    const result = await api.projects(activeToken, id)
    setProjects(result)
    setProjectId((current) => current && result.some((project) => project.id === current && !project.archived) ? current : result.find((project) => !project.archived)?.id ?? null)
  }, [])

  const loadMembers = useCallback(async () => {
    if (!token || !workspaceId) { setMembers([]); return }
    try { setMembers(await api.members(token, workspaceId)) }
    catch (cause) { setError(errorMessage(cause)) }
  }, [token, workspaceId])

  const loadInvitations = useCallback(async () => {
    if (!token || !workspaceId || !canManageWorkspace) { setInvitations([]); return }
    try { setInvitations(await api.invitations(token, workspaceId)) }
    catch (cause) { setError(errorMessage(cause)) }
  }, [token, workspaceId, canManageWorkspace])

  const loadTasks = useCallback(async (offset = 0, append = false) => {
    if (!token || !workspaceId) { setTasks([]); return }
    setLoading(true)
    try {
      let rows: Task[]
      if (search.trim().length >= 2 && scope === 'all') {
        rows = await api.searchTasks(token, workspaceId, projectId, search.trim())
        if (statusFilter) rows = rows.filter((task) => task.status === statusFilter)
        if (priorityFilter) rows = rows.filter((task) => task.priority === priorityFilter)
        setTasks(rows); setHasMore(false); setNextOffset(rows.length)
      } else {
        const result = await api.tasks(token, { workspaceId, projectId: projectId ?? undefined, scope, status: statusFilter || undefined, priority: priorityFilter || undefined, q: search.trim() || undefined, offset })
        rows = result.items
        setTasks((current) => append ? [...current, ...rows] : rows)
        setHasMore(result.hasMore); setNextOffset(result.offset + rows.length)
      }
    } catch (cause) {
      if (cause instanceof ApiError && cause.status === 401) { storeToken(null); setToken(null); setUser(null); setTasks([]) }
      else setError(errorMessage(cause))
    } finally { setLoading(false) }
  }, [token, workspaceId, projectId, scope, statusFilter, priorityFilter, search])

  const loadInsights = useCallback(async () => {
    if (!token) return
    // These panels are independent: a failed notification request must never prevent
    // analytics or the activity log from being displayed.
    const [statsResult, auditResult, inboxResult] = await Promise.allSettled([
      api.analytics(token, workspaceId ?? undefined),
      api.audit(token, workspaceId ?? undefined),
      api.notifications(token),
    ])

    if (statsResult.status === 'fulfilled') setAnalytics(statsResult.value)
    else setError(`Could not load analytics: ${errorMessage(statsResult.reason)}`)

    if (auditResult.status === 'fulfilled') setAuditEntries(auditResult.value)
    else setError(`Could not load activity: ${errorMessage(auditResult.reason)}`)

    if (inboxResult.status === 'fulfilled') {
      setNotifications(inboxResult.value.items)
      setUnreadCount(inboxResult.value.unreadCount)
      setNotificationError('')
    } else {
      setNotificationError(errorMessage(inboxResult.reason))
    }
  }, [token, workspaceId])

  const loadCalendar = useCallback(async () => {
    if (!token) return
    const from = isoDate(startOfMonth(calendarMonth))
    const to = isoDate(endOfMonth(calendarMonth))
    try { setCalendarTasks(await api.calendar(token, from, to, workspaceId ?? undefined)) }
    catch (cause) { setError(errorMessage(cause)) }
  }, [token, workspaceId, calendarMonth])

  // Restore access from the short-lived access token or rotate the HttpOnly refresh cookie.
  useEffect(() => {
    let mounted = true
    async function restore() {
      try {
        let activeToken = storedToken()
        let activeUser: User | null = null
        if (activeToken) {
          try { activeUser = await api.me(activeToken) } catch { activeToken = null }
        }
        if (!activeToken || !activeUser) {
          activeToken = await api.refresh()
          if (activeToken) activeUser = await api.me(activeToken)
        }
        if (mounted && activeToken && activeUser) { setToken(activeToken); setUser(activeUser) }
        else if (mounted) storeToken(null)
      } catch { if (mounted) storeToken(null) }
      finally { if (mounted) setBooting(false) }
    }
    void restore()
    return () => { mounted = false }
  }, [])

  useEffect(() => {
    if (!token || !invitationToken || invitationProcessed.current) return
    invitationProcessed.current = true
    let active = true
    api.acceptInvitation(token, invitationToken).then(async (workspace) => {
      if (!active) return
      window.history.replaceState(null, '', window.location.pathname + window.location.search)
      await loadWorkspaces(token, workspace.id)
      notify(`You joined ${workspace.name}.`)
    }).catch((cause) => {
      if (active) setError(`Could not accept invitation: ${errorMessage(cause)}`)
      window.history.replaceState(null, '', window.location.pathname + window.location.search)
    })
    return () => { active = false }
  }, [token, invitationToken, loadWorkspaces, notify])

  useEffect(() => {
    const onToken = (event: Event) => {
      const refreshed = (event as CustomEvent<string>).detail
      if (refreshed) setToken(refreshed)
    }
    window.addEventListener('taskflow:token-refreshed', onToken)
    return () => window.removeEventListener('taskflow:token-refreshed', onToken)
  }, [])

  useEffect(() => {
    if (!token) return
    void loadWorkspaces(token)
  }, [token, loadWorkspaces])
  useEffect(() => { if (token && workspaceId) void loadProjects(token, workspaceId) }, [token, workspaceId, loadProjects])
  useEffect(() => { if (token && workspaceId) void loadTasks() }, [token, workspaceId, projectId, loadTasks])
  useEffect(() => { if (token && workspaceId) { void loadMembers(); void loadInvitations(); void loadInsights() } }, [token, workspaceId, loadMembers, loadInvitations, loadInsights])
  useEffect(() => { if (token && page === 'calendar') void loadCalendar() }, [token, page, loadCalendar])
  useEffect(() => {
    if (!token) return
    const timer = window.setInterval(() => { void loadInsights(); if (page === 'tasks' || page === 'overview') void loadTasks() }, 30_000)
    return () => window.clearInterval(timer)
  }, [token, page, loadInsights, loadTasks])

  // A one-time ticket lets browsers use WebSockets without putting reusable JWTs into URLs.
  useEffect(() => {
    if (!token) return
    let stopped = false
    let socket: WebSocket | null = null
    let retry: number | undefined
    let ticketRequest: number | undefined
    const connect = async () => {
      try {
        const { ticket } = await api.websocketTicket(token)
        if (stopped) return
        const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
        socket = new WebSocket(`${protocol}//${window.location.host}/ws/tasks?ticket=${encodeURIComponent(ticket)}`)
        socket.onmessage = () => { void loadTasks(); void loadInsights() }
        socket.onclose = () => { if (!stopped) retry = window.setTimeout(connect, 5000) }
        socket.onerror = () => socket?.close()
      } catch { if (!stopped) retry = window.setTimeout(connect, 12_000) }
    }
    ticketRequest = window.setTimeout(() => { void connect() }, 400)
    return () => { stopped = true; if (ticketRequest) window.clearTimeout(ticketRequest); if (retry) window.clearTimeout(retry); socket?.close() }
  }, [token, loadTasks, loadInsights])

  useEffect(() => { document.documentElement.dataset.theme = theme; window.localStorage.setItem('taskflow.theme', theme) }, [theme])
  useEffect(() => { if (!toast) return; const timer = window.setTimeout(() => setToast(''), 3500); return () => window.clearTimeout(timer) }, [toast])

  const counts = useMemo(() => ({
    all: tasks.length,
    todo: tasks.filter((task) => task.status === 'TODO').length,
    active: tasks.filter((task) => task.status === 'IN_PROGRESS').length,
    done: tasks.filter((task) => task.status === 'DONE').length,
  }), [tasks])

  function onAuthenticated(newToken: string, authenticatedUser: User) {
    setToken(newToken); setUser(authenticatedUser); setPage('overview'); setToast(`Welcome, ${authenticatedUser.login}!`)
  }
  async function logout() {
    await api.logout(); setToken(null); setUser(null); setTasks([]); setWorkspaces([]); setWorkspaceId(null); setProjects([]); setProjectId(null); setPage('overview'); setToast('You have been signed out.')
  }
  async function saveTask(payload: TaskPayload) {
    if (!token) throw new Error('You need to sign in again.')
    if (taskDialog) await api.updateTask(token, taskDialog.id, payload)
    else await api.createTask(token, payload)
    setTaskDialog(undefined); await loadTasks(); await loadInsights(); notify(taskDialog ? 'Task changes saved.' : 'Task created.')
  }
  async function deleteTask() {
    if (!token || !taskDialog) return
    await api.deleteTask(token, taskDialog.id)
    setTaskDialog(undefined); setDetailsTask(null); await loadTasks(); await loadInsights(); notify('Task deleted.')
  }
  async function moveTask(task: Task, status: TaskStatus) {
    if (!token || task.status === status) return
    try { await api.updateTask(token, task.id, { ...taskPayload(task), status }); await loadTasks(); notify(`Moved to ${statusLabel[status].toLowerCase()}.`) }
    catch (cause) { setError(errorMessage(cause)) }
  }
  async function createWorkspace(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!token || !workspaceName.trim()) return
    try { const created = await api.createWorkspace(token, workspaceName.trim()); setWorkspaceName(''); await loadWorkspaces(token, created.id); notify('Workspace created.') }
    catch (cause) { setError(errorMessage(cause)) }
  }
  async function createProject(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!token || !workspaceId || !projectName.trim()) return
    try { const created = await api.createProject(token, workspaceId, projectName.trim(), projectDescription.trim()); setProjectName(''); setProjectDescription(''); await loadProjects(token, workspaceId); setProjectId(created.id); notify('Project created.') }
    catch (cause) { setError(errorMessage(cause)) }
  }
  async function toggleProjectArchive(project: Project) {
    if (!token || !workspaceId || !canManageWorkspace) return
    const action = project.archived ? 'restore' : 'archive'
    if (!window.confirm(`${action === 'archive' ? 'Archive' : 'Restore'} project “${project.name}”?`)) return
    try {
      await api.archiveProject(token, workspaceId, project.id, !project.archived)
      await loadProjects(token, workspaceId)
      notify(project.archived ? 'Project restored.' : 'Project archived.')
    } catch (cause) { setError(errorMessage(cause)) }
  }
  async function renameProject(project: Project) {
    if (!token || !workspaceId || !canManageWorkspace || project.archived) return
    const name = window.prompt('New project name', project.name)
    if (name === null || !name.trim()) return
    try {
      await api.updateProject(token, workspaceId, project.id, name.trim(), project.description)
      await loadProjects(token, workspaceId)
      notify('Project updated.')
    } catch (cause) { setError(errorMessage(cause)) }
  }

  async function addMember(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (!token || !workspaceId || !memberLogin.trim()) return
    setMemberBusy(true)
    try { await api.addMember(token, workspaceId, memberLogin.trim(), memberRole); setMemberLogin(''); await loadMembers(); notify('Workspace member added.') }
    catch (cause) { setError(errorMessage(cause)) }
    finally { setMemberBusy(false) }
  }
  async function removeMember(id: number) {
    if (!token || !workspaceId) return
    try { await api.removeMember(token, workspaceId, id); await loadMembers(); notify('Member removed.') }
    catch (cause) { setError(errorMessage(cause)) }
  }
  async function createInvitation() {
    if (!token || !workspaceId || !canManageWorkspace) return
    setInvitationBusy(true)
    try {
      const created = await api.createInvitation(token, workspaceId, invitationRole)
      const link = `${window.location.origin}/app#invite=${encodeURIComponent(created.token)}`
      try { await navigator.clipboard.writeText(link); notify('Invitation link copied. It expires in 7 days.') }
      catch { window.prompt('Copy this invitation link. It expires in 7 days:', link); notify('Invitation link created.') }
      await loadInvitations()
    } catch (cause) { setError(errorMessage(cause)) }
    finally { setInvitationBusy(false) }
  }
  async function revokeInvitation(id: number) {
    if (!token || !workspaceId) return
    try { await api.revokeInvitation(token, workspaceId, id); await loadInvitations(); notify('Invitation revoked.') }
    catch (cause) { setError(errorMessage(cause)) }
  }
  async function openNotification(item: UserNotification) {
    if (!token) return
    try {
      if (!item.readAt) { await api.readNotification(token, item.id); await loadInsights() }
      setNotificationOpen(false)
      if (item.link?.startsWith('/app')) {
        const taskId = Number(new URL(item.link, window.location.origin).searchParams.get('task'))
        if (Number.isSafeInteger(taskId) && taskId > 0) {
          const task = await api.task(token, taskId)
          setWorkspaceId(task.workspaceId)
          setProjectId(task.projectId)
          setScope('mine')
          setPage('tasks')
          setDetailsTask(task)
        }
      }
    } catch (cause) { setError(errorMessage(cause)) }
  }
  async function readAllNotifications() { if (!token) return; await api.readAllNotifications(token); await loadInsights() }
  function go(next: Page) { setPage(next); setMobileNavOpen(false); setNotificationOpen(false) }

  if (booting) return <div className="boot-screen"><div className="boot-mark"><CheckSquare size={25}/></div><span className="spinner"/></div>
  if (!token || !user) return <AuthScreen onAuthenticated={onAuthenticated}/>

  const filteredTasks = tasks
  const pageTitle: Record<Page, string> = { overview: 'Overview', tasks: 'My tasks', calendar: 'Calendar', timeline: 'Timeline', analytics: 'Analytics', activity: 'Activity log', members: 'Workspace members' }
  const currentMonthTitle = calendarMonth.toLocaleDateString(undefined, { month: 'long', year: 'numeric' })
  const firstDay = startOfMonth(calendarMonth)
  const calendarStart = new Date(firstDay); calendarStart.setDate(firstDay.getDate() - ((firstDay.getDay() + 6) % 7))
  const calendarCells = Array.from({ length: 42 }, (_, index) => { const day = new Date(calendarStart); day.setDate(calendarStart.getDate() + index); return day })
  const timelineStart = startOfMonth(new Date())
  const timelineEnd = new Date(timelineStart); timelineEnd.setDate(timelineEnd.getDate() + 30)
  const timelineDays = Math.max(1, Math.round((timelineEnd.getTime() - timelineStart.getTime()) / 86_400_000))

  return <div className="app-shell">
    <aside className={`sidebar ${mobileNavOpen ? 'sidebar-open' : ''}`}>
      <div className="sidebar-top"><a className="brand" href="/app"><span className="brand-mark"><CheckSquare size={21} strokeWidth={2.6}/></span><span>taskflow</span></a><button type="button" className="icon-button sidebar-close" onClick={() => setMobileNavOpen(false)} aria-label="Close navigation"><X size={18}/></button></div>
      <div className="workspace-switcher workspace-switcher-active"><div className="workspace-avatar">{activeWorkspace?.name.slice(0, 2).toUpperCase() ?? 'TF'}</div><div className="workspace-meta"><strong>{activeWorkspace?.name ?? 'No workspace'}</strong><span>{activeWorkspace?.memberRole ?? 'Create a workspace'}</span></div><ChevronDown size={16} className="muted-icon"/></div>
      <div className="nav-label">WORKSPACE</div>
      <nav className="main-nav" aria-label="Main navigation">
        <button type="button" className={`nav-item ${page === 'overview' ? 'active' : ''}`} onClick={() => go('overview')}><LayoutDashboard size={18}/><span>Overview</span></button>
        <button type="button" className={`nav-item ${page === 'tasks' ? 'active' : ''}`} onClick={() => go('tasks')}><ClipboardList size={18}/><span>Tasks</span><span className="nav-count">{counts.all}</span></button>
        <button type="button" className={`nav-item ${page === 'calendar' ? 'active' : ''}`} onClick={() => go('calendar')}><CalendarDays size={18}/><span>Calendar</span></button>
        <button type="button" className={`nav-item ${page === 'timeline' ? 'active' : ''}`} onClick={() => go('timeline')}><Activity size={18}/><span>Timeline / Gantt</span></button>
        <button type="button" className={`nav-item ${page === 'analytics' ? 'active' : ''}`} onClick={() => go('analytics')}><Zap size={18}/><span>My analytics</span></button>
        <button type="button" className={`nav-item ${page === 'activity' ? 'active' : ''}`} onClick={() => go('activity')}><FileText size={18}/><span>Activity log</span></button>
        <button type="button" className={`nav-item ${page === 'members' ? 'active' : ''}`} onClick={() => go('members')}><Users size={18}/><span>Members</span></button>
      </nav>
      <div className="sidebar-spacer"/>
      <div className="sidebar-help"><div className="help-orbit"><ShieldCheck size={17}/></div><strong>Your work stays yours</strong><p>Personal tasks and analytics are scoped to your account. Shared work is limited to workspace members.</p><div className="help-progress"><span style={{ width: `${analytics?.completionRate ?? 0}%` }}/></div><small>{Math.round(analytics?.completionRate ?? 0)}% personal completion rate</small></div>
      <div className="sidebar-bottom"><a href="/docs" target="_blank" rel="noreferrer" className="nav-item"><FileText size={17}/><span>API documentation</span><ArrowRight size={14} className="nav-external"/></a><div className="profile-row"><div className="profile-avatar">{user.login.slice(0, 1).toUpperCase()}</div><div className="profile-meta"><strong>{user.login}</strong><span>{user.role === 'ADMIN' ? 'Platform administrator' : 'Workspace user'}</span></div><button type="button" className="icon-button profile-logout" onClick={() => void logout()} aria-label="Sign out" title="Sign out"><LogOut size={17}/></button></div></div>
    </aside>
    {mobileNavOpen && <button className="mobile-scrim" type="button" aria-label="Close navigation" onClick={() => setMobileNavOpen(false)}/>}

    <main className="main-content">
      <header className="topbar"><button className="icon-button mobile-menu" onClick={() => setMobileNavOpen(true)} aria-label="Open navigation"><Menu size={20}/></button><div className="breadcrumbs"><span>{activeWorkspace?.name ?? 'Workspace'}</span><span className="breadcrumb-divider">/</span><strong>{pageTitle[page]}</strong></div><div className="topbar-actions"><a href="/docs" target="_blank" rel="noreferrer" className="top-link">API docs</a><span className="topbar-separator"/><div className="notification-anchor"><button type="button" className="icon-button" onClick={() => setNotificationOpen((value) => !value)} aria-label="Notifications"><Bell size={18}/>{unreadCount > 0 && <span className="notification-badge">{unreadCount > 99 ? '99+' : unreadCount}</span>}</button>{notificationOpen && <NotificationPanel items={notifications} unreadCount={unreadCount} loadError={notificationError} onRead={(item) => void openNotification(item)} onReadAll={() => void readAllNotifications()} onClose={() => setNotificationOpen(false)}/>}</div><button type="button" className="icon-button theme-toggle" onClick={() => setTheme(theme === 'light' ? 'dark' : 'light')} aria-label="Toggle theme">{theme === 'light' ? <Moon size={18}/> : <Sun size={18}/>}</button><button type="button" className="top-avatar" title={`${user.login} (${user.role})`}>{user.login.slice(0, 1).toUpperCase()}</button></div></header>

      <div className="page-container">
        {(error) && <div className="page-alert"><AlertCircle size={16}/><span>{error}</span><button type="button" onClick={() => setError('')}><X size={14}/></button></div>}
        <section className="workspace-toolbar"><div className="workspace-selectors"><label><span>Workspace</span><select className="toolbar-select" value={workspaceId ?? ''} onChange={(event) => { setWorkspaceId(Number(event.target.value)); setProjectId(null) }}><option value="" disabled>Select workspace</option>{workspaces.map((item) => <option value={item.id} key={item.id}>{item.name}</option>)}</select></label><label><span>Project</span><select className="toolbar-select" value={projectId ?? ''} onChange={(event) => setProjectId(event.target.value ? Number(event.target.value) : null)}><option value="">All projects</option>{projects.filter((item) => !item.archived).map((item) => <option value={item.id} key={item.id}>{item.name}</option>)}</select></label></div><div className="workspace-actions"><details className="quick-create"><summary><Plus size={15}/> New workspace</summary><form onSubmit={createWorkspace}><input className="text-input" value={workspaceName} onChange={(event) => setWorkspaceName(event.target.value)} placeholder="Workspace name" maxLength={120}/><button className="button button-primary" disabled={!workspaceName.trim()}>Create</button></form></details>{canManageWorkspace && <details className="quick-create"><summary><FolderKanban size={15}/> New project</summary><form onSubmit={createProject}><input className="text-input" value={projectName} onChange={(event) => setProjectName(event.target.value)} placeholder="Project name" maxLength={120}/><input className="text-input" value={projectDescription} onChange={(event) => setProjectDescription(event.target.value)} placeholder="Description (optional)" maxLength={1000}/><button className="button button-primary" disabled={!projectName.trim() || !workspaceId}>Create</button></form></details>}<details className="quick-create"><summary><Settings2 size={15}/> Manage projects</summary><div className="project-management-list">{projects.length ? projects.map((project) => <div className="project-management-row" key={project.id}><span><strong>{project.name}</strong><small>{project.archived ? 'Archived' : 'Active'}</small></span>{canManageWorkspace && <div>{!project.archived && <button type="button" className="text-action" onClick={() => void renameProject(project)}>Rename</button>}<button type="button" className="text-action" onClick={() => void toggleProjectArchive(project)}>{project.archived ? 'Restore' : 'Archive'}</button></div>}</div>) : <p className="muted-note">No projects in this workspace.</p>}</div></details></div></section>

        {page === 'overview' && <>
          <section className="welcome-row"><div><div className="eyebrow welcome-eyebrow"><span className="eyebrow-dot"/> PERSONAL WORKSPACE</div><h1>{greeting()}, {user.login}<span className="wave">✦</span></h1><p className="welcome-copy">Your own workload, deadlines and progress — all in one place.</p></div>{canEditTasks && <button type="button" className="button button-primary new-task-button" onClick={() => setTaskDialog(null)}><Plus size={18}/> New task</button>}</section>
          <section className="stats-grid"><MetricCard label="My tasks" value={analytics?.total ?? counts.all} note="Assigned to you or created by you" icon={<ClipboardList size={18}/>} tone="violet"/><MetricCard label="In progress" value={analytics?.inProgress ?? counts.active} note="Work currently moving" icon={<Activity size={18}/>} tone="blue"/><MetricCard label="Completed" value={analytics?.done ?? counts.done} note={`${Math.round(analytics?.completionRate ?? 0)}% completion rate`} icon={<CheckCircle2 size={18}/>} tone="green"/><MetricCard label="Overdue" value={analytics?.overdue ?? 0} note={`${analytics?.dueSoon ?? 0} due in the next 7 days`} icon={<Clock3 size={18}/>} tone="orange"/></section>
          <div className="overview-section-heading"><div><h2>My task board</h2><p>Tasks that belong to your personal workload</p></div><button className="button button-secondary" onClick={() => go('tasks')}>Open tasks <ArrowRight size={15}/></button></div>
          <TaskBoard tasks={filteredTasks.slice(0, 12)} onOpen={setDetailsTask} onEdit={setTaskDialog} onMove={(task, status) => void moveTask(task, status)} onCreate={(status) => { setTaskDialog(null); setStatusFilter(status) }} canEdit={canEditTasks}/>
          <div className="page-footer"><span>TaskFlow · Collaborative project management</span><span><span className="online-dot"/> API-connected workspace</span></div>
        </>}

        {page === 'tasks' && <>
          <section className="welcome-row compact-welcome"><div><div className="eyebrow">TASK MANAGEMENT</div><h1>Tasks</h1><p className="welcome-copy">Plan, prioritize and move work forward.</p></div>{canEditTasks && <button className="button button-primary" onClick={() => setTaskDialog(null)}><Plus size={17}/> New task</button>}</section>
          <section className="task-toolbar task-toolbar-extended"><div className="search-box"><Search size={16}/><input id="task-search" value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Search tasks..."/><kbd>Ctrl K</kbd></div><select className="toolbar-select" value={scope} onChange={(event) => setScope(event.target.value as 'mine' | 'all')}><option value="mine">My tasks</option><option value="all">Workspace tasks</option></select><select className="toolbar-select" value={statusFilter} onChange={(event) => setStatusFilter(event.target.value)}><option value="">All statuses</option><option value="TODO">To do</option><option value="IN_PROGRESS">In progress</option><option value="DONE">Completed</option></select><select className="toolbar-select" value={priorityFilter} onChange={(event) => setPriorityFilter(event.target.value)}><option value="">All priorities</option><option value="LOW">Low</option><option value="NORMAL">Normal</option><option value="HIGH">High</option><option value="URGENT">Urgent</option></select><button className="button button-secondary refresh-button" onClick={() => void loadTasks()}><Activity size={15}/> Refresh</button></section>
          <div className="tasks-summary-row"><span>{tasks.length} loaded tasks · {scope === 'mine' ? 'personal view' : 'workspace view'}</span><span>{scope === 'all' && search.trim().length >= 2 ? 'Elasticsearch workspace search' : 'PostgreSQL task filters'}</span></div>
          <TaskBoard tasks={filteredTasks} onOpen={setDetailsTask} onEdit={setTaskDialog} onMove={(task, status) => void moveTask(task, status)} onCreate={(status) => { setTaskDialog(null); setStatusFilter(status) }} canEdit={canEditTasks}/>
          {loading && <div className="loading-panel"><span className="spinner spinner-small"/> Loading tasks...</div>}
          {hasMore && <div className="load-more-wrap"><button className="button button-secondary" onClick={() => void loadTasks(nextOffset, true)} disabled={loading}>Load more tasks <ArrowDown size={15}/></button></div>}
        </>}

        {page === 'calendar' && <>
          <section className="section-heading"><div><div className="eyebrow">DEADLINES</div><h1>Calendar</h1><p>Personal tasks with due dates in this month.</p></div><div className="calendar-controls"><button className="button button-secondary" onClick={() => setCalendarMonth(new Date(calendarMonth.getFullYear(), calendarMonth.getMonth() - 1, 1))}><ArrowLeft size={15}/></button><strong>{currentMonthTitle}</strong><button className="button button-secondary" onClick={() => setCalendarMonth(new Date(calendarMonth.getFullYear(), calendarMonth.getMonth() + 1, 1))}><ArrowRight size={15}/></button></div></section>
          <div className="calendar-grid"><div className="calendar-weekdays">{['Mon','Tue','Wed','Thu','Fri','Sat','Sun'].map((day) => <span key={day}>{day}</span>)}</div><div className="calendar-days">{calendarCells.map((day) => { const key = isoDate(day); const dayTasks = calendarTasks.filter((task) => task.dueDate === key); const inMonth = day.getMonth() === calendarMonth.getMonth(); return <div className={`calendar-day ${inMonth ? '' : 'outside-month'} ${key === isoDate(new Date()) ? 'today' : ''}`} key={key}><strong>{day.getDate()}</strong>{dayTasks.slice(0, 3).map((task) => <button type="button" key={task.id} className={`calendar-task ${task.status.toLowerCase()}`} onClick={() => setDetailsTask(task)} title={task.title}>{task.title}</button>)}{dayTasks.length > 3 && <small>+{dayTasks.length - 3} more</small>}</div> })}</div></div>
        </>}

        {page === 'timeline' && <>
          <section className="section-heading"><div><div className="eyebrow">PROJECT SCHEDULE</div><h1>Timeline / Gantt</h1><p>Task duration is drawn from start date to due date. Tasks without dates are not placed on the timeline.</p></div><button className="button button-secondary" onClick={() => void loadTasks()}><Activity size={15}/> Refresh</button></section>
          <div className="gantt-panel"><div className="gantt-header"><div className="gantt-task-title">Task</div><div className="gantt-scale">{Array.from({ length: 5 }, (_, i) => { const d = new Date(timelineStart); d.setDate(d.getDate() + i * 7); return <span key={i}>{d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' })}</span> })}</div></div>
            {tasks.filter((task) => { if (!task.startDate && !task.dueDate) return false; const start = new Date(`${task.startDate || task.dueDate}T00:00:00`); const end = new Date(`${task.dueDate || task.startDate}T00:00:00`); return end >= timelineStart && start <= timelineEnd }).map((task) => { const start = new Date(`${task.startDate || task.dueDate}T00:00:00`); const end = new Date(`${task.dueDate || task.startDate}T00:00:00`); const from = Math.max(0, Math.min(timelineDays, (start.getTime() - timelineStart.getTime()) / 86_400_000)); const to = Math.max(from + 1, Math.min(timelineDays, (end.getTime() - timelineStart.getTime()) / 86_400_000 + 1)); const left = from / timelineDays * 100; const width = Math.max(1.5, (to - from) / timelineDays * 100); return <div className="gantt-row" key={task.id}><button className="gantt-task-title" onClick={() => setDetailsTask(task)}>{task.title}</button><div className="gantt-track"><span className={`gantt-bar ${task.status.toLowerCase()} ${task.priority.toLowerCase()}`} style={{ left: `${left}%`, width: `${width}%` }} title={`${task.startDate || task.dueDate} → ${task.dueDate || task.startDate}`}/></div></div> })}
            {!tasks.some((task) => task.startDate || task.dueDate) && <p className="muted-note gantt-empty">Add start and due dates to tasks to see the schedule here.</p>}
          </div>
        </>}

        {page === 'analytics' && <>
          <section className="section-heading"><div><div className="eyebrow">PERSONAL PERFORMANCE</div><h1>My analytics</h1><p>Statistics are calculated only for tasks assigned to you or created by you while unassigned.</p></div><button className="button button-secondary" onClick={() => void loadInsights()}><Activity size={15}/> Refresh</button></section>
          <section className="stats-grid"><MetricCard label="Total personal tasks" value={analytics?.total ?? 0} note="Across your accessible workspaces" icon={<ClipboardList size={18}/>} tone="violet"/><MetricCard label="Completed" value={analytics?.done ?? 0} note={`${Math.round(analytics?.completionRate ?? 0)}% of personal workload`} icon={<CheckCircle2 size={18}/>} tone="green"/><MetricCard label="Overdue" value={analytics?.overdue ?? 0} note="Needs attention" icon={<Clock3 size={18}/>} tone="orange"/><MetricCard label="Completed this week" value={analytics?.completedLast7Days ?? 0} note={`${analytics?.dueSoon ?? 0} due soon`} icon={<Zap size={18}/>} tone="blue"/></section>
          <div className="analytics-panel"><div className="overview-section-heading"><div><h2>Workload by status</h2><p>Your tasks, not the entire team's total</p></div><strong>{Math.round(analytics?.completionRate ?? 0)}% complete</strong></div>{columns.map((column) => { const value = column.status === 'TODO' ? analytics?.todo ?? 0 : column.status === 'IN_PROGRESS' ? analytics?.inProgress ?? 0 : analytics?.done ?? 0; const total = analytics?.total ?? 0; return <div className="analytics-bar-row" key={column.status}><span>{column.label}</span><div className="analytics-bar"><i className={column.status.toLowerCase()} style={{ width: `${total ? value / total * 100 : 0}%` }}/></div><strong>{value}</strong></div> })}</div>
        </>}

        {page === 'activity' && <>
          <section className="section-heading"><div><div className="eyebrow">AUDIT TRAIL</div><h1>Activity log</h1><p>Important changes inside this workspace are recorded with actor and timestamp.</p></div><button className="button button-secondary" onClick={() => void loadInsights()}><Activity size={15}/> Refresh</button></section>
          <div className="activity-feed">{auditEntries.length ? auditEntries.map((entry) => <article className="activity-row" key={entry.id}><div className="activity-icon"><Activity size={16}/></div><div className="activity-copy"><strong>{entry.actorLogin ?? 'Former user'} <span>{entry.action.toLowerCase()}</span> {entry.entityType.toLowerCase()}</strong><small>{entry.changes}</small><time>{new Date(entry.createdAt).toLocaleString()}</time></div><span className="activity-id">#{entry.entityId ?? entry.id}</span></article>) : <div className="empty-state"><div className="empty-illustration"><FileText size={25}/></div><h3>No activity yet</h3><p>Task, project and membership changes will appear here.</p></div>}</div>
        </>}

        {page === 'members' && <>
          <section className="section-heading"><div><div className="eyebrow">COLLABORATION</div><h1>Workspace members</h1><p>Invite existing TaskFlow users and control what they can do in this workspace.</p></div><span className="member-count"><Users size={16}/>{members.length} members</span></section>
          {canManageWorkspace && <>
            <form className="member-invite-form" onSubmit={addMember}><div><label className="form-label" htmlFor="member-login">Username</label><input id="member-login" className="text-input" value={memberLogin} onChange={(event) => setMemberLogin(event.target.value)} placeholder="Existing TaskFlow username" maxLength={32}/></div><div><label className="form-label" htmlFor="member-role">Workspace role</label><select id="member-role" className="text-input" value={memberRole} onChange={(event) => setMemberRole(event.target.value)}><option value="MEMBER">Member — edit tasks</option><option value="VIEWER">Viewer — read only</option><option value="MANAGER">Manager — manage workspace</option></select></div><button className="button button-primary" disabled={memberBusy || !memberLogin.trim()}><Plus size={16}/> Add member</button></form>
            <div className="invite-link-panel"><div><strong>Share an invitation link</strong><p>Anyone with this link can join this workspace. The link can be used once and expires in 7 days.</p></div><select className="text-input" aria-label="Invitation role" value={invitationRole} onChange={(event) => setInvitationRole(event.target.value)}><option value="MEMBER">Member</option><option value="VIEWER">Viewer</option><option value="MANAGER">Manager</option></select><button type="button" className="button button-secondary" onClick={() => void createInvitation()} disabled={invitationBusy}><Copy size={15}/>{invitationBusy ? 'Creating…' : 'Create link'}</button></div>
            {invitations.length > 0 && <div className="active-invitations"><h3>Active invitation links</h3>{invitations.map((invite) => <div className="invitation-row" key={invite.id}><span><strong>{invite.memberRole}</strong><small>Expires {new Date(invite.expiresAt).toLocaleString()}</small></span><button type="button" className="icon-button" title="Revoke invitation" onClick={() => void revokeInvitation(invite.id)}><X size={15}/></button></div>)}</div>}
          </>}
          <div className="members-list">{members.map((member) => <article className="member-row" key={member.userId}><div className="profile-avatar">{member.login.slice(0, 1).toUpperCase()}</div><div className="member-copy"><strong>{member.login}{member.userId === activeWorkspace?.ownerId && <span className="owner-tag">OWNER</span>}</strong><small>User ID #{member.userId}</small></div><span className={`role-chip role-${member.role.toLowerCase()}`}>{member.role}</span>{canManageWorkspace && member.userId !== activeWorkspace?.ownerId && <button className="icon-button" title="Remove member" onClick={() => void removeMember(member.userId)}><X size={16}/></button>}</article>)}</div>
          {!canManageWorkspace && <p className="muted-note">Only workspace owners and managers can change membership.</p>}
        </>}
      </div>
    </main>

    {taskDialog !== undefined && canEditTasks && <TaskDialog task={taskDialog} projects={projects} members={members} tasks={tasks} defaultProjectId={projectId ?? undefined} onClose={() => setTaskDialog(undefined)} onSave={saveTask} onDelete={taskDialog && (canManageWorkspace || (activeWorkspace?.memberRole === 'MEMBER' && taskDialog.createdBy === user.id)) ? deleteTask : undefined}/>}
    {detailsTask && token && <TaskDetailsDialog token={token} task={detailsTask} tasks={tasks} readOnly={!canEditTasks} onClose={() => setDetailsTask(null)} onChanged={() => { void loadTasks(); void loadInsights() }}/ >}
    {toast && <div className="toast"><span className="toast-check"><Check size={13}/></span>{toast}<button type="button" onClick={() => setToast('')}><X size={14}/></button></div>}
  </div>
}
