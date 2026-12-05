export type TaskStatus = 'TODO' | 'IN_PROGRESS' | 'DONE'
export type TaskPriority = 'LOW' | 'NORMAL' | 'HIGH' | 'URGENT'
export type UserRole = 'USER' | 'ADMIN'
export type WorkspaceRole = 'OWNER' | 'MANAGER' | 'MEMBER' | 'VIEWER'

export interface User {
  id: number
  login: string
  role: UserRole
}

export interface TokenResponse {
  accessToken: string
  expiresIn: number
  tokenType: string
}

export interface Credentials {
  login: string
  password: string
}

export interface Workspace {
  id: number
  name: string
  ownerId: number
  memberRole: WorkspaceRole
}

export interface Project {
  id: number
  workspaceId: number
  name: string
  description: string
  archived: boolean
}

export interface WorkspaceMember {
  userId: number
  login: string
  role: WorkspaceRole
}

export interface Task {
  id: number
  projectId: number
  workspaceId: number
  title: string
  description: string
  status: TaskStatus
  priority: TaskPriority
  startDate: string | null
  dueDate: string | null
  createdBy: number
  assigneeId: number | null
  parentTaskId: number | null
  estimateMinutes: number | null
  labels: string[]
  createdAt: string
  updatedAt: string
  completedAt: string | null
}

export interface TaskPage {
  items: Task[]
  limit: number
  offset: number
  hasMore: boolean
}

export interface TaskPayload {
  title: string
  description: string
  status: TaskStatus
  priority: TaskPriority
  startDate: string | null
  dueDate: string | null
  projectId?: number
  assigneeId: number | null
  parentTaskId: number | null
  estimateMinutes: number | null
  labels: string[]
}

export interface TaskComment {
  id: number
  taskId: number
  authorId: number
  authorLogin: string
  content: string
  createdAt: string
  updatedAt: string
}

export interface ChecklistItem {
  id: number
  taskId: number
  text: string
  done: boolean
  sortOrder: number
  createdBy: number
}

export interface TaskDependency {
  taskId: number
  dependsOnTaskId: number
  dependsOnTitle: string
  dependsOnStatus: TaskStatus
}

export interface TaskAttachment {
  id: number
  taskId: number
  uploadedBy: number
  originalName: string
  contentType: string
  sizeBytes: number
  createdAt: string
}

export interface TaskAnalytics {
  total: number
  todo: number
  inProgress: number
  done: number
  overdue: number
  dueSoon: number
  completedLast7Days: number
  completionRate: number
}

export interface AuditEntry {
  id: number
  actorId: number | null
  actorLogin: string | null
  entityType: string
  entityId: number | null
  action: string
  changes: string
  createdAt: string
}

export interface UserNotification {
  id: number
  type: string
  title: string
  body: string
  link: string | null
  readAt: string | null
  createdAt: string
}

export interface NotificationResponse {
  items: UserNotification[]
  unreadCount: number
}

export interface ApiErrorPayload {
  code?: string
  message?: string
}


export interface WorkspaceInvitation {
  id: number
  workspaceId: number
  memberRole: WorkspaceRole
  createdAt: string
  expiresAt: string
}

export interface CreatedWorkspaceInvitation {
  invitation: WorkspaceInvitation
  token: string
}
