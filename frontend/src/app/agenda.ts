import { DatePipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { Api, Appointment, startOfToday } from './api';

/** Barber: upcoming appointments grouped by day, with the client's name; can cancel. */
@Component({
  selector: 'app-agenda',
  imports: [DatePipe],
  template: `
    <h1>Mi agenda</h1>
    @for (day of days(); track day.key) {
      <h2 class="cap">{{ day.date | date: "EEEE d 'de' MMMM" }}</h2>
      @for (a of day.items; track a.id) {
        <div class="card row" [class.cancelled]="a.status === 'CANCELLED'">
          <div>
            <strong>{{ a.startsAt | date: 'HH:mm' }}–{{ a.endsAt | date: 'HH:mm' }}</strong>
            <div class="muted">{{ clients()[a.clientId] ?? '…' }} · {{ statusLabel[a.status] }}</div>
          </div>
          @if (a.status === 'BOOKED') {
            <button type="button" class="secondary" (click)="cancel(a)">Cancelar</button>
          }
        </div>
      }
    } @empty {
      <p class="muted">No tienes citas próximas. Comparte el enlace de esta página con tus clientes para que reserven.</p>
    }
  `,
})
export class Agenda {
  private api = inject(Api);
  readonly statusLabel = { BOOKED: 'Reservada', CANCELLED: 'Cancelada', COMPLETED: 'Completada' };
  appointments = signal<Appointment[]>([]);
  clients = signal<Record<string, string>>({});

  days = computed(() => {
    const groups = new Map<string, { key: string; date: Date; items: Appointment[] }>();
    for (const a of this.appointments()) {
      const date = new Date(a.startsAt);
      const key = date.toDateString();
      if (!groups.has(key)) groups.set(key, { key, date, items: [] });
      groups.get(key)!.items.push(a);
    }
    return [...groups.values()];
  });

  constructor() {
    this.load();
  }

  load() {
    this.api.mine(startOfToday()).subscribe((list) => {
      this.appointments.set(list);
      for (const id of new Set(list.map((a) => a.clientId))) {
        if (this.clients()[id]) continue;
        this.api.user(id).subscribe((u) => this.clients.update((c) => ({ ...c, [id]: u.name })));
      }
    });
  }

  cancel(a: Appointment) {
    if (confirm('¿Cancelar esta cita? Se le avisará al cliente.')) this.api.cancel(a.id).subscribe(() => this.load());
  }
}
