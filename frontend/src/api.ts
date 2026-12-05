import type {
  ApiErrorPayload, AuditEntry, ChecklistItem, Credentials, NotificationResponse, Project,
  Task, TaskAnalytics, TaskAttachment, TaskComment, TaskDependency, TaskPage, TaskPayload,
  TokenResponse, User, Workspace, WorkspaceMember, WorkspaceInvitation, CreatedWorkspaceInvitation,
} from './types'

const PAGE_SIZE = 50
let refreshInFlight: Promise<string | null> | null = null

export class ApiError extends Error {
  constructor(message: string, public readonly status: number, public readonly code?: string) {
    super(message)
    this.name = 'ApiError'
  }
}

function parseError(body: unknown, status: number): ApiError {
  const payload = (body ?? {}) as ApiErrorPayload
  return new ApiError(payload.message || `Request failed (${status})`, status, payload.code)
}

// Keep short-lived access JWTs in memory rather than persistent browser storage.
// A page reload restores the session through the HttpOnly refresh cookie.
let accessToken: string | null = null

function saveToken(token: string | null): void {
  accessToken = token
}

export function storedToken(): string | null {
  return accessToken
}

export function storeToken(token: string | null): void {
  saveToken(token)
}

async function refreshAccessToken(): Promise<string | null> {
  if (!refreshInFlight) {
    refreshInFlight = (async () => {
      try {
        const response = await fetch('/auth/refresh', { method: 'POST', credentials: 'same-origin', headers: { Accept: 'application/json' } })
        if (!response.ok) {
          saveToken(null)
          return null
        }
        const body = await response.json() as TokenResponse
        saveToken(body.accessToken)
        window.dispatchEvent(new CustomEvent('taskflow:token-refreshed', { detail: body.accessToken }))
        return body.accessToken
      } catch {
        return null
      } finally {
        refreshInFlight = null
      }
    })()
  }
  return refreshInFlight
}

async function send(path: string, token: string | undefined, init: RequestInit): Promise<Response> {
  const headers = new Headers(init.headers)
  headers.set('Accept', 'application/json')
  const isForm = typeof FormData !== 'undefined' && init.body instanceof FormData
  if (init.body && !isForm && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  const activeToken = token || storedToken()
  if (activeToken) headers.set('Authorization', `Bearer ${activeToken}`)
  let response = await fetch(path, { ...init, headers, credentials: 'same-origin' })

  const isAuthEndpoint = path.startsWith('/auth/login') || path.startsWith('/auth/register') || path.startsWith('/auth/refresh') || path.startsWith('/auth/logout')
  if (response.status === 401 && activeToken && !isAuthEndpoint) {
    const renewed = await refreshAccessToken()
    if (renewed) {
      const retryHeaders = new Headers(headers)
      retryHeaders.set('Authorization', `Bearer ${renewed}`)
      response = await fetch(path, { ...init, headers: retryHeaders, credentials: 'same-origin' })
    }
  }
  return response
}

async function request<T>(path: string, token?: string, init: RequestInit = {}): Promise<T> {
  const response = await send(path, token, init)
  if (response.status === 204) return undefined as T
  const raw = await response.text()
  let body: unknown = undefined
  if (raw) {
    try { body = JSON.parse(raw) as unknown } catch { body = raw }
  }
  if (!response.ok) throw parseError(body, response.status)
  return body as T
}

function queryString(values: Record<string, string | number | boolean | null | undefined>): string {
  const params = new URLSearchParams()
  Object.entries(values).forEach(([key, value]) => {
    if (value !== null && value !== undefined && value !== '') params.set(key, String(value))
  })
  const result = params.toString()
  return result ? `?${result}` : ''
}

export const api = {
  login: (credentials: Credentials) => request<TokenResponse>('/auth/login', undefined, { method: 'POST', body: JSON.stringify(credentials) }),
  register: (credentials: Credentials) => request<User>('/auth/register', undefined, { method: 'POST', body: JSON.stringify(credentials) }),
  me: (token: string) => request<User>('/auth/me', token),
  refresh: () => refreshAccessToken(),
  logout: async () => { try { await request<void>('/auth/logout', storedToken() || undefined, { method: 'POST' }) } finally { saveToken(null) } },
  workspaces: (token: string) => request<Workspace[]>('/workspaces', token),
  createWorkspace: (token: string, name: string) => request<Workspace>('/workspaces', token, { method: 'POST', body: JSON.stringify({ name }) }),
  projects: (token: string, workspaceId: number) => request<Project[]>(`/workspaces/${workspaceId}/projects`, token),
  createProject: (token: string, workspaceId: number, name: string, description: string) => request<Project>(`/workspaces/${workspaceId}/projects`, token, { method: 'POST', body: JSON.stringify({ name, description }) }),
  updateProject: (token: string, workspaceId: number, projectId: number, name: string, description: string) => request<Project>(`/workspaces/${workspaceId}/projects/${projectId}`, token, { method: 'PATCH', body: JSON.stringify({ name, description }) }),
  archiveProject: (token: string, workspaceId: number, projectId: number, archived: boolean) => request<Project>(`/workspaces/${workspaceId}/projects/${projectId}/archive`, token, { method: 'PATCH', body: JSON.stringify({ archived }) }),
  members: (token: string, workspaceId: number) => request<WorkspaceMember[]>(`/workspaces/${workspaceId}/members`, token),
  invitations: (token: string, workspaceId: number) => request<WorkspaceInvitation[]>(`/workspaces/${workspaceId}/invitations`, token),
  createInvitation: (token: string, workspaceId: number, memberRole: string) => request<CreatedWorkspaceInvitation>(`/workspaces/${workspaceId}/invitations`, token, { method: 'POST', body: JSON.stringify({ memberRole }) }),
  revokeInvitation: (token: string, workspaceId: number, invitationId: number) => request<void>(`/workspaces/${workspaceId}/invitations/${invitationId}`, token, { method: 'DELETE' }),
  acceptInvitation: (token: string, inviteToken: string) => request<Workspace>('/invitations/accept', token, { method: 'POST', body: JSON.stringify({ token: inviteToken }) }),
  addMember: (token: string, workspaceId: number, login: string, memberRole: string) => request<WorkspaceMember>(`/workspaces/${workspaceId}/members`, token, { method: 'POST', body: JSON.stringify({ login, memberRole }) }),
  removeMember: (token: string, workspaceId: number, memberId: number) => request<void>(`/workspaces/${workspaceId}/members/${memberId}`, token, { method: 'DELETE' }),
  tasks: (token: string, filters: { workspaceId?: number; projectId?: number; scope?: 'mine' | 'all'; status?: string; priority?: string; q?: string; offset?: number } = {}) =>
    request<TaskPage>(`/tasks${queryString({ limit: PAGE_SIZE, offset: filters.offset ?? 0, workspaceId: filters.workspaceId, projectId: filters.projectId, scope: filters.scope ?? 'mine', status: filters.status, priority: filters.priority, q: filters.q })}`, token),
  searchTasks: (token: string, workspaceId: number, projectId: number | null, q: string) => request<Task[]>(`/search/tasks${queryString({ workspaceId, projectId, q })}`, token),
  createTask: (token: string, payload: TaskPayload) => request<Task>('/tasks', token, { method: 'POST', body: JSON.stringify(payload) }),
  task: (token: string, id: number) => request<Task>(`/tasks/${id}`, token),
  updateTask: (token: string, id: number, payload: TaskPayload) => {
    const update = { title: payload.title, description: payload.description, status: payload.status, priority: payload.priority, startDate: payload.startDate, dueDate: payload.dueDate, assigneeId: payload.assigneeId, parentTaskId: payload.parentTaskId, estimateMinutes: payload.estimateMinutes, labels: payload.labels }
    return request<Task>(`/tasks/${id}`, token, { method: 'PUT', body: JSON.stringify(update) })
  },
  deleteTask: (token: string, id: number) => request<void>(`/tasks/${id}`, token, { method: 'DELETE' }),
  analytics: (token: string, workspaceId?: number) => request<TaskAnalytics>(`/analytics/me${queryString({ workspaceId })}`, token),
  calendar: (token: string, from: string, to: string, workspaceId?: number) => request<Task[]>(`/calendar${queryString({ from, to, workspaceId })}`, token),
  audit: (token: string, workspaceId?: number) => request<AuditEntry[]>(`/audit${queryString({ workspaceId, limit: 100 })}`, token),
  comments: (token: string, taskId: number) => request<TaskComment[]>(`/tasks/${taskId}/comments`, token),
  addComment: (token: string, taskId: number, content: string) => request<TaskComment>(`/tasks/${taskId}/comments`, token, { method: 'POST', body: JSON.stringify({ content }) }),
  checklist: (token: string, taskId: number) => request<ChecklistItem[]>(`/tasks/${taskId}/checklist`, token),
  addChecklistItem: (token: string, taskId: number, text: string) => request<ChecklistItem>(`/tasks/${taskId}/checklist`, token, { method: 'POST', body: JSON.stringify({ text }) }),
  updateChecklistItem: (token: string, taskId: number, itemId: number, done: boolean) => request<ChecklistItem>(`/tasks/${taskId}/checklist/${itemId}`, token, { method: 'PATCH', body: JSON.stringify({ done }) }),
  dependencies: (token: string, taskId: number) => request<TaskDependency[]>(`/tasks/${taskId}/dependencies`, token),
  addDependency: (token: string, taskId: number, dependsOnTaskId: number) => request<{ created: boolean }>(`/tasks/${taskId}/dependencies`, token, { method: 'POST', body: JSON.stringify({ dependsOnTaskId }) }),
  removeDependency: (token: string, taskId: number, dependsOnTaskId: number) => request<{ deleted: boolean }>(`/tasks/${taskId}/dependencies/${dependsOnTaskId}`, token, { method: 'DELETE' }),
  attachments: (token: string, taskId: number) => request<TaskAttachment[]>(`/tasks/${taskId}/attachments`, token),
  uploadAttachment: (token: string, taskId: number, file: File) => {
    const form = new FormData(); form.append('file', file)
    return request<TaskAttachment>(`/tasks/${taskId}/attachments`, token, { method: 'POST', body: form })
  },
  deleteAttachment: (token: string, taskId: number, attachmentId: number) => request<void>(`/tasks/${taskId}/attachments/${attachmentId}`, token, { method: 'DELETE' }),
  downloadAttachment: async (token: string, taskId: number, attachmentId: number, name: string) => {
    const response = await send(`/tasks/${taskId}/attachments/${attachmentId}/download`, token, {})
    if (!response.ok) throw parseError(await response.json().catch(() => ({})), response.status)
    const blob = await response.blob()
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a'); anchor.href = url; anchor.download = name; anchor.click()
    URL.revokeObjectURL(url)
  },
  notifications: (token: string) => request<NotificationResponse>('/notifications', token),
  readNotification: (token: string, id: number) => request<{ read: boolean }>(`/notifications/${id}/read`, token, { method: 'POST' }),
  readAllNotifications: (token: string) => request<{ updated: number }>('/notifications/read-all', token, { method: 'POST' }),
  websocketTicket: (token: string) => request<{ ticket: string }>('/notifications/ws-ticket', token, { method: 'POST' }),
}

export function taskPayload(task: Task, projectId?: number): TaskPayload {
  return {
    title: task.title, description: task.description, status: task.status, priority: task.priority,
    startDate: task.startDate, dueDate: task.dueDate, projectId: projectId ?? task.projectId,
    assigneeId: task.assigneeId, parentTaskId: task.parentTaskId,
    estimateMinutes: task.estimateMinutes, labels: task.labels,
  }
}
