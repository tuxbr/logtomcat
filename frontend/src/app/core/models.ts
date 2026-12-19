export type Role = 'ADMIN' | 'LEITOR';

export interface User {
  username: string;
  role: Role;
}

export type ServerAction = 'VIEW' | 'SEARCH' | 'STREAM' | 'DOWNLOAD';

export const ACTION_LABEL: Record<ServerAction, string> = {
  VIEW: 'Ver',
  SEARCH: 'Buscar',
  STREAM: 'Ao vivo',
  DOWNLOAD: 'Baixar',
};

/** Ações concedíveis a um grupo, na ordem de exibição (VIEW é implícita). */
export const GRANTABLE_ACTIONS: ServerAction[] = ['SEARCH', 'STREAM', 'DOWNLOAD'];

export interface ServerSummary {
  id: number;
  name: string;
  baseUrl: string;
  tomcatVersion?: string;
  status: 'ONLINE' | 'OFFLINE';
  actions: ServerAction[];
}

export interface ServerInput {
  name: string;
  baseUrl: string;
  tomcatVersion?: string;
  /** Vazio em uma edição mantém o token atual. */
  token?: string;
}

export interface ServerTestResult {
  ok: boolean;
  info?: { agentVersion?: string; logsDir?: string; serverInfo?: string };
  error?: string;
}

export interface LogFileInfo {
  name: string;
  size: number;
  lastModified: number;
}

export interface LogEntry {
  timestamp: string | null;
  level: string | null;
  text: string;
}

export interface SearchResult {
  entries: LogEntry[];
  truncated: boolean;
}

export interface SearchQuery {
  text?: string;
  regex?: boolean;
  /** yyyy-MM-ddTHH:mm[:ss], hora local do servidor. */
  from?: string;
  to?: string;
  limit?: number;
}

export interface AppUserRow {
  id: number;
  username: string;
  role: Role;
  active: boolean;
}

export interface NewUser {
  username: string;
  password: string;
  role: Role;
}

export interface AuditEvent {
  at: string;
  username: string;
  serverName: string;
  file: string | null;
  action: 'LIST' | 'TAIL' | 'SEARCH' | 'STREAM' | 'DOWNLOAD';
}

export interface AuditPage {
  content: AuditEvent[];
  totalElements: number;
  page: number;
  size: number;
}

export interface AdminAuditEvent {
  at: string;
  actor: string;
  action: string;
  targetType: string;
  targetName: string;
  details: string | null;
}

export interface AdminAuditPage {
  content: AdminAuditEvent[];
  totalElements: number;
  page: number;
  size: number;
}

export interface AuditFilter {
  username?: string;
  serverId?: number;
  page?: number;
  size?: number;
}

export interface Ref {
  id: number;
  name: string;
}

export interface AccessGroup {
  id: number;
  name: string;
  description: string | null;
  actions: ServerAction[];
  servers: Ref[];
  users: Ref[];
}

export interface GroupInput {
  name: string;
  description?: string;
  actions: ServerAction[];
  serverIds: number[];
  userIds: number[];
}
