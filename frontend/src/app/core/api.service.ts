import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import {
  AdminAuditPage,
  AccessGroup,
  AppUserRow,
  AuditFilter,
  AuditPage,
  ChangelogRelease,
  GroupInput,
  LogFileInfo,
  NewUser,
  Profile,
  ProfileInput,
  SearchQuery,
  SearchResult,
  ServerInput,
  ServerSummary,
  ServerTestResult,
} from './models';

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);

  // ---- servidores
  listServers(): Observable<ServerSummary[]> {
    return this.http.get<ServerSummary[]>('/api/servers');
  }
  createServer(body: ServerInput): Observable<ServerSummary> {
    return this.http.post<ServerSummary>('/api/servers', body);
  }
  updateServer(id: number, body: ServerInput): Observable<ServerSummary> {
    return this.http.put<ServerSummary>(`/api/servers/${id}`, body);
  }
  setServerActive(id: number, active: boolean): Observable<ServerSummary> {
    return this.http.put<ServerSummary>(`/api/servers/${id}/active`, { active });
  }
  deleteServer(id: number): Observable<void> {
    return this.http.delete<void>(`/api/servers/${id}`);
  }
  testServer(id: number): Observable<ServerTestResult> {
    return this.http.post<ServerTestResult>(`/api/servers/${id}/test`, {});
  }
  /** Testa os dados do formulário sem gravar; token vazio com id usa o token guardado. */
  testServerDraft(body: { id: number | null; baseUrl: string; token: string }): Observable<ServerTestResult> {
    return this.http.post<ServerTestResult>('/api/servers/test', body);
  }

  // ---- logs
  listFiles(serverId: number): Observable<LogFileInfo[]> {
    return this.http.get<LogFileInfo[]>(`/api/servers/${serverId}/files`);
  }
  tail(serverId: number, file: string, lines: number): Observable<{ lines: string[] }> {
    return this.http.get<{ lines: string[] }>(this.fileUrl(serverId, file, 'tail'), {
      params: new HttpParams().set('lines', lines),
    });
  }
  search(serverId: number, file: string, q: SearchQuery): Observable<SearchResult> {
    let params = new HttpParams();
    if (q.text) params = params.set('text', q.text);
    if (q.regex) params = params.set('regex', 'true');
    if (q.from) params = params.set('from', q.from);
    if (q.to) params = params.set('to', q.to);
    if (q.limit) params = params.set('limit', q.limit);
    return this.http.get<SearchResult>(this.fileUrl(serverId, file, 'search'), { params });
  }
  downloadUrl(serverId: number, file: string): string {
    return this.fileUrl(serverId, file, 'download');
  }
  streamUrl(serverId: number, file: string): string {
    return this.fileUrl(serverId, file, 'stream');
  }

  // ---- usuários
  listUsers(): Observable<AppUserRow[]> {
    return this.http.get<AppUserRow[]>('/api/users');
  }
  createUser(body: NewUser): Observable<AppUserRow> {
    return this.http.post<AppUserRow>('/api/users', body);
  }
  updateUser(id: number, body: { profileIds?: number[]; active?: boolean; fullName?: string }): Observable<AppUserRow> {
    return this.http.put<AppUserRow>(`/api/users/${id}`, body);
  }
  deleteUser(id: number): Observable<void> {
    return this.http.delete<void>(`/api/users/${id}`);
  }
  resetPassword(id: number, password: string, mustChangePassword: boolean): Observable<void> {
    return this.http.post<void>(`/api/users/${id}/password`, { password, mustChangePassword });
  }

  // ---- perfis
  listProfiles(): Observable<Profile[]> {
    return this.http.get<Profile[]>('/api/profiles');
  }
  createProfile(body: ProfileInput): Observable<Profile> {
    return this.http.post<Profile>('/api/profiles', body);
  }
  updateProfile(id: number, body: ProfileInput): Observable<Profile> {
    return this.http.put<Profile>(`/api/profiles/${id}`, body);
  }
  setProfileActive(id: number, active: boolean): Observable<Profile> {
    return this.http.put<Profile>(`/api/profiles/${id}/active`, { active });
  }
  deleteProfile(id: number): Observable<void> {
    return this.http.delete<void>(`/api/profiles/${id}`);
  }

  // ---- grupos
  listGroups(): Observable<AccessGroup[]> {
    return this.http.get<AccessGroup[]>('/api/groups');
  }
  createGroup(body: GroupInput): Observable<AccessGroup> {
    return this.http.post<AccessGroup>('/api/groups', body);
  }
  updateGroup(id: number, body: GroupInput): Observable<AccessGroup> {
    return this.http.put<AccessGroup>(`/api/groups/${id}`, body);
  }
  setGroupActive(id: number, active: boolean): Observable<AccessGroup> {
    return this.http.put<AccessGroup>(`/api/groups/${id}/active`, { active });
  }
  deleteGroup(id: number): Observable<void> {
    return this.http.delete<void>(`/api/groups/${id}`);
  }

  // ---- novidades
  changelog(): Observable<ChangelogRelease[]> {
    return this.http.get<ChangelogRelease[]>('/api/changelog');
  }
  /** Não mostrar mais, após o login, as publicações até esta. */
  dismissChangelog(id: number): Observable<void> {
    return this.http.put<void>('/api/changelog/dismissed', { id });
  }

  // ---- tutorial
  /** Não abrir mais o tutorial após o login. */
  markTutorialSeen(): Observable<void> {
    return this.http.put<void>('/api/tutorial/seen', null);
  }

  // ---- auditoria
  audit(f: AuditFilter): Observable<AuditPage> {
    let params = new HttpParams().set('page', f.page ?? 0).set('size', f.size ?? 50);
    if (f.username) params = params.set('username', f.username);
    if (f.serverId != null) params = params.set('serverId', f.serverId);
    return this.http.get<AuditPage>('/api/audit', { params });
  }

  adminAudit(f: { actor?: string; page?: number; size?: number }): Observable<AdminAuditPage> {
    let params = new HttpParams().set('page', f.page ?? 0).set('size', f.size ?? 50);
    if (f.actor) params = params.set('actor', f.actor);
    return this.http.get<AdminAuditPage>('/api/audit/admin', { params });
  }

  private fileUrl(serverId: number, file: string, op: string): string {
    return `/api/servers/${serverId}/files/${encodeURIComponent(file)}/${op}`;
  }
}
