import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, finalize, firstValueFrom, map, tap } from 'rxjs';
import { User } from './models';

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);

  readonly user = signal<User | null>(null);
  readonly isAdmin = computed(() => this.user()?.role === 'ADMIN');

  /** Houve login nesta página e ninguém o consumiu ainda; recarregar a página não conta como login. */
  private freshLogin = false;

  login(username: string, password: string): Observable<User> {
    return this.http
      .post<User>('/api/auth/login', { username, password })
      .pipe(
        tap((u) => {
          this.freshLogin = true;
          this.user.set(u);
        }),
      );
  }

  logout(): Observable<void> {
    return this.http.post<void>('/api/auth/logout', {}).pipe(
      map(() => undefined),
      finalize(() => this.clear()),
    );
  }

  /** Troca a própria senha; no sucesso, a marca de troca obrigatória deixa de valer. */
  changePassword(currentPassword: string, newPassword: string): Observable<void> {
    return this.http.post<void>('/api/auth/password', { currentPassword, newPassword }).pipe(
      tap(() => this.user.update((u) => u && { ...u, mustChangePassword: false })),
    );
  }

  /** Carrega o usuário da sessão atual. Também faz o backend emitir o cookie XSRF-TOKEN. */
  async loadMe(): Promise<void> {
    try {
      this.user.set(await firstValueFrom(this.http.get<User>('/api/auth/me')));
    } catch {
      this.user.set(null);
    }
  }

  /** Usado no logout e quando o backend responde 401: a sessão acabou. */
  clear(): void {
    this.freshLogin = false;
    this.user.set(null);
  }

  /** Verdadeiro uma única vez após cada login. */
  consumeLogin(): boolean {
    const fresh = this.freshLogin;
    this.freshLogin = false;
    return fresh;
  }
}
