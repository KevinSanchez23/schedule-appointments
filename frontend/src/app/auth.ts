import { HttpClient, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';

export type Role = 'CLIENT' | 'PROFESSIONAL';

export interface Session {
  token: string;
  userId: string;
  role: Role;
  expiresAt: number; // ms
}

const KEY = 'session';

/** The JWT from user-service, kept in localStorage; its payload says who the user is and their role. */
@Injectable({ providedIn: 'root' })
export class Auth {
  private http = inject(HttpClient);
  private router = inject(Router);
  private session = signal<Session | null>(load());

  readonly user = computed(() => {
    const s = this.session();
    return s && s.expiresAt > Date.now() ? s : null;
  });

  get token() {
    return this.user()?.token ?? null;
  }

  login(email: string, password: string) {
    return this.http.post<{ accessToken: string }>('/auth/login', { email, password });
  }

  register(name: string, email: string, password: string, role: Role) {
    return this.http.post('/users', { name, email, password, role });
  }

  start(token: string) {
    const session = parse(token);
    localStorage.setItem(KEY, token);
    this.session.set(session);
    this.router.navigateByUrl(home(session.role));
  }

  logout() {
    localStorage.removeItem(KEY);
    this.session.set(null);
    this.router.navigateByUrl('/login');
  }
}

export function home(role: Role) {
  return role === 'PROFESSIONAL' ? '/agenda' : '/reservar';
}

function load(): Session | null {
  const token = localStorage.getItem(KEY);
  try {
    return token ? parse(token) : null;
  } catch {
    return null;
  }
}

// Only reads the payload for the UI; the services verify the signature on every request
function parse(token: string): Session {
  const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
  return { token, userId: payload.sub, role: payload.role, expiresAt: payload.exp * 1000 };
}

/** Adds the token to every request; a 401 on an authenticated call means it expired, so log out. */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(Auth);
  const token = auth.token;
  const request = token ? req.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : req;
  return next(request).pipe(
    catchError((err: HttpErrorResponse) => {
      if (err.status === 401 && token) auth.logout();
      return throwError(() => err);
    }),
  );
};
