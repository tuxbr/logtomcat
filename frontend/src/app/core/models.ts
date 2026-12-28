export type Role = 'ADMIN' | 'LEITOR';

export interface User {
  username: string;
  role: Role;
  profiles: string[];
  /** Marcado pelo administrador: até trocar a senha, só a tela de troca fica disponível. */
  mustChangePassword: boolean;
  /** Já viu o tutorial do primeiro acesso. */
  tutorialSeen: boolean;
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

export type ServerType = 'TOMCAT' | 'DOCKER';

export type ServerCategory = 'PRODUCAO' | 'HOMOLOGACAO' | 'DESENVOLVIMENTO' | 'TESTE';

export const CATEGORY_LABEL: Record<ServerCategory, string> = {
  PRODUCAO: 'Produção',
  HOMOLOGACAO: 'Homologação',
  DESENVOLVIMENTO: 'Desenvolvimento',
  TESTE: 'Teste',
};

/** Categorias na ordem de exibição. */
export const CATEGORIES = Object.keys(CATEGORY_LABEL) as ServerCategory[];

export interface ServerSummary {
  id: number;
  name: string;
  baseUrl: string;
  type: ServerType;
  tomcatVersion?: string;
  /** Ausente ou nula = sem categoria. */
  category?: ServerCategory | null;
  /** DISABLED = desativado: o agente não é consultado. */
  status: 'ONLINE' | 'OFFLINE' | 'DISABLED';
  /** O backend sempre envia; ausente vale ativo. Desativado só chega para administradores. */
  active?: boolean;
  actions: ServerAction[];
  /** Só para administradores. */
  groups?: ServerGroupRef[];
}

/** Grupo de um servidor; `partial` = o grupo oculta algum container dele. */
export interface ServerGroupRef extends Ref {
  partial?: boolean;
}

export interface ServerInput {
  name: string;
  baseUrl: string;
  type: ServerType;
  tomcatVersion?: string;
  category: ServerCategory | null;
  /** Vazio em uma edição mantém o token atual. */
  token?: string;
  groupIds: number[];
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
  /** Nome da pessoa, para exibir. */
  fullName: string;
  profiles: Ref[];
  admin: boolean;
  active: boolean;
  /** Usuário criado na instalação: não perde o Administrador nem é desativado. */
  initialAdmin: boolean;
  /** Precisa trocar a senha no próximo login. */
  mustChangePassword: boolean;
}

export interface NewUser {
  username: string;
  fullName: string;
  password: string;
  profileIds: number[];
  mustChangePassword: boolean;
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
  profiles: Ref[];
  active: boolean;
  /** Containers ocultos, só dos servidores que ocultam algum; ausente = vê todos. */
  hiddenFiles?: Record<number, string[]>;
}

export interface GroupInput {
  name: string;
  description?: string;
  actions: ServerAction[];
  serverIds: number[];
  userIds: number[];
  profileIds: number[];
  /** Sempre enviado: o que faltar aqui vira "nenhum container oculto". */
  hiddenFiles: Record<number, string[]>;
}

export interface Profile {
  id: number;
  name: string;
  description: string | null;
  system: boolean;
  userCount: number;
  /** Perfil inativo não recebe novos usuários; quem já o tem continua com ele. */
  active: boolean;
}

export interface ProfileInput {
  name: string;
  description?: string;
}

export type ChangelogType = 'NOVO' | 'MELHORIA' | 'CORRECAO';

export const CHANGELOG_LABEL: Record<ChangelogType, string> = {
  NOVO: 'Novo',
  MELHORIA: 'Melhoria',
  CORRECAO: 'Correção',
};

/** Publicação de novidades; `date` em yyyy-MM-dd. */
export interface ChangelogRelease {
  id: number;
  /** Nula nas publicações anteriores ao controle de versão. */
  version: string | null;
  date: string;
  /** Ainda não dispensada pelo usuário e entre as mais recentes: aparece após o login. */
  pending: boolean;
  items: { type: ChangelogType; text: string }[];
}
