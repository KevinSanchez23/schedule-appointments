import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, Appointment, User, startOfToday } from './api';

const OPEN_HOUR = 9; // first slot 9:00
const CLOSE_HOUR = 19; // last slot ends 19:00
const SLOT_MINUTES = 60;

interface Slot {
  start: Date;
  end: Date;
  free: boolean;
}

/** Client: pick a barber, a day and a free hour; see and cancel their own appointments. */
@Component({
  selector: 'app-book',
  imports: [FormsModule, DatePipe],
  template: `
    <h1>Reservar cita</h1>
    <section class="card">
      <label>
        Barbero
        <select name="barber" [ngModel]="barberId()" (ngModelChange)="barberId.set($event); loadSlots()">
          <option value="" disabled>Elige un barbero</option>
          @for (b of barbers(); track b.id) {
            <option [value]="b.id">{{ b.name }}</option>
          }
        </select>
      </label>
      @if (barbers().length === 0) {
        <p class="muted">Todavía no hay barberos registrados.</p>
      }
      <label>Día <input type="date" name="day" [min]="today" [ngModel]="day()" (ngModelChange)="day.set($event); loadSlots()" /></label>

      @if (barberId()) {
        <div class="slots" role="group" aria-label="Horarios">
          @for (s of slots(); track s.start.getTime()) {
            <button type="button" [disabled]="!s.free || busy()" (click)="book(s)">{{ s.start | date: 'HH:mm' }}</button>
          } @empty {
            <p class="muted">Cargando horarios…</p>
          }
        </div>
      }
      @if (message()) {
        <p [class]="messageIsError() ? 'error' : 'ok'" role="status">{{ message() }}</p>
      }
    </section>

    <h2>Mis citas</h2>
    @for (a of mine(); track a.id) {
      <div class="card row">
        <div>
          <strong class="cap">{{ a.startsAt | date: "EEEE d 'de' MMMM, HH:mm" }}</strong>
          <div class="muted">con {{ barberName(a.professionalId) }} · {{ statusLabel[a.status] }}</div>
        </div>
        @if (a.status === 'BOOKED') {
          <button type="button" class="secondary" (click)="cancel(a)">Cancelar</button>
        }
      </div>
    } @empty {
      <p class="muted">No tienes citas próximas.</p>
    }
  `,
})
export class Book {
  private api = inject(Api);
  readonly today = isoDay(new Date());
  readonly statusLabel = { BOOKED: 'Reservada', CANCELLED: 'Cancelada', COMPLETED: 'Completada' };

  barbers = signal<User[]>([]);
  barberId = signal('');
  day = signal(this.today);
  taken = signal<Appointment[]>([]);
  mine = signal<Appointment[]>([]);
  busy = signal(false);
  message = signal('');
  messageIsError = signal(false);

  slots = computed<Slot[]>(() => {
    const [y, m, d] = this.day().split('-').map(Number);
    const now = Date.now();
    const result: Slot[] = [];
    for (let min = OPEN_HOUR * 60; min + SLOT_MINUTES <= CLOSE_HOUR * 60; min += SLOT_MINUTES) {
      const start = new Date(y, m - 1, d, 0, min);
      const end = new Date(start.getTime() + SLOT_MINUTES * 60_000);
      const overlaps = this.taken().some(
        (a) => a.status === 'BOOKED' && new Date(a.startsAt) < end && new Date(a.endsAt) > start,
      );
      result.push({ start, end, free: start.getTime() > now && !overlaps });
    }
    return result;
  });

  constructor() {
    this.api.barbers().subscribe((b) => this.barbers.set(b));
    this.loadMine();
  }

  loadSlots() {
    if (!this.barberId() || !this.day()) return;
    const [y, m, d] = this.day().split('-').map(Number);
    this.taken.set([]);
    this.api.barberAppointments(this.barberId(), new Date(y, m - 1, d)).subscribe((a) => this.taken.set(a));
  }

  loadMine() {
    this.api.mine(startOfToday()).subscribe((a) => this.mine.set(a));
  }

  book(slot: Slot) {
    this.busy.set(true);
    this.message.set('');
    this.api.book(this.barberId(), slot.start, slot.end).subscribe({
      next: () => {
        this.show(false, `Listo, tu cita: ${slot.start.toLocaleString('es-MX', { dateStyle: 'full', timeStyle: 'short' })}`);
        this.loadSlots();
        this.loadMine();
      },
      error: (e: HttpErrorResponse) => {
        this.show(true,
          e.status === 409 ? 'Ese horario se acaba de ocupar. Elige otro.'
          // a new account reaches the scheduling service a moment after sign-up (events through Kafka)
          : e.status === 400 ? 'Tu cuenta se está activando. Intenta de nuevo en unos segundos.'
          : 'No se pudo reservar. Intenta de nuevo.');
        this.loadSlots();
      },
    });
  }

  cancel(a: Appointment) {
    if (!confirm('¿Cancelar esta cita?')) return;
    this.api.cancel(a.id).subscribe(() => {
      this.loadMine();
      this.loadSlots();
    });
  }

  barberName(id: string) {
    return this.barbers().find((b) => b.id === id)?.name ?? 'tu barbero';
  }

  private show(isError: boolean, text: string) {
    this.busy.set(false);
    this.messageIsError.set(isError);
    this.message.set(text);
  }
}

function isoDay(d: Date) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
