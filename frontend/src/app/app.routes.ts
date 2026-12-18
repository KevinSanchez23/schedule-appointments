import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import { Agenda } from './agenda';
import { Auth, Role, home } from './auth';
import { Book } from './book';
import { Login } from './login';

// Logged-in users with the right role only; others go to login or to their own home page
const allow = (role: Role): CanActivateFn => () => {
  const user = inject(Auth).user();
  const router = inject(Router);
  if (!user) return router.parseUrl('/login');
  return user.role === role || router.parseUrl(home(user.role));
};

const startPage: CanActivateFn = () => {
  const user = inject(Auth).user();
  return inject(Router).parseUrl(user ? home(user.role) : '/login');
};

export const routes: Routes = [
  { path: 'login', component: Login, title: 'Entrar' },
  { path: 'reservar', component: Book, canActivate: [allow('CLIENT')], title: 'Reservar cita' },
  { path: 'agenda', component: Agenda, canActivate: [allow('PROFESSIONAL')], title: 'Mi agenda' },
  { path: '**', canActivate: [startPage], children: [] },
];
