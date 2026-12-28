import { Routes } from '@angular/router';
import { adminGuard, anonymousGuard, authGuard, passwordChangeGuard } from './core/auth.guard';

export const routes: Routes = [
  {
    path: 'login',
    canActivate: [anonymousGuard],
    loadComponent: () => import('./login/login.component').then((m) => m.LoginComponent),
  },
  {
    path: 'trocar-senha',
    canActivate: [passwordChangeGuard],
    loadComponent: () => import('./login/change-password.component').then((m) => m.ChangePasswordComponent),
  },
  {
    path: '',
    canActivate: [authGuard],
    loadComponent: () => import('./shell.component').then((m) => m.ShellComponent),
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./viewer/viewer-workspace.component').then((m) => m.ViewerWorkspaceComponent),
      },
      {
        path: 'admin',
        canActivate: [adminGuard],
        children: [
          { path: 'servidores', loadComponent: () => import('./admin/servers.component').then((m) => m.ServersComponent) },
          { path: 'usuarios', loadComponent: () => import('./admin/users.component').then((m) => m.UsersComponent) },
          { path: 'perfis', loadComponent: () => import('./admin/profiles.component').then((m) => m.ProfilesComponent) },
          { path: 'grupos', loadComponent: () => import('./admin/groups.component').then((m) => m.GroupsComponent) },
          { path: 'auditoria', loadComponent: () => import('./admin/audit.component').then((m) => m.AuditComponent) },
          { path: '', pathMatch: 'full', redirectTo: 'servidores' },
        ],
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
