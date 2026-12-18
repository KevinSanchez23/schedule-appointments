import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { map } from 'rxjs';

export interface User {
  id: string;
  name: string;
  email: string;
  role: string;
}

export interface Appointment {
  id: string;
  professionalId: string;
  clientId: string;
  startsAt: string;
  endsAt: string;
  status: 'BOOKED' | 'CANCELLED' | 'COMPLETED';
}

interface Page<T> {
  content: T[];
}

/** Calls to the gateway, same origin: /users, /appointments (CloudFront in production, ng serve's proxy locally). */
@Injectable({ providedIn: 'root' })
export class Api {
  private http = inject(HttpClient);

  barbers() {
    return this.http.get<User[]>('/users', { params: { role: 'PROFESSIONAL' } });
  }

  user(id: string) {
    return this.http.get<User>(`/users/${id}`);
  }

  // shortcut: first 100 only, plenty for one barber's day
  barberAppointments(professionalId: string, from: Date) {
    return this.http
      .get<Page<Appointment>>('/appointments', { params: { professionalId, from: from.toISOString(), size: 100 } })
      .pipe(map((p) => p.content));
  }

  mine(from: Date) {
    return this.http
      .get<Page<Appointment>>('/appointments/mine', { params: { from: from.toISOString(), size: 100 } })
      .pipe(map((p) => p.content));
  }

  book(professionalId: string, startsAt: Date, endsAt: Date) {
    return this.http.post<Appointment>('/appointments', {
      professionalId,
      startsAt: startsAt.toISOString(),
      endsAt: endsAt.toISOString(),
    });
  }

  cancel(id: string) {
    return this.http.post<Appointment>(`/appointments/${id}/cancel`, {});
  }
}

export function startOfToday() {
  const d = new Date();
  d.setHours(0, 0, 0, 0);
  return d;
}
