import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { switchMap } from 'rxjs';
import { Auth, Role } from './auth';

@Component({
  selector: 'app-login',
  imports: [FormsModule],
  template: `
    <h1>{{ registering() ? 'Crear cuenta' : 'Entrar' }}</h1>
    <form (ngSubmit)="submit()" class="card">
      @if (registering()) {
        <label>Nombre <input name="name" [(ngModel)]="name" required maxlength="100" autocomplete="name" /></label>
        <fieldset>
          <legend>Soy</legend>
          <label class="inline"><input type="radio" name="role" value="CLIENT" [(ngModel)]="role" /> Cliente</label>
          <label class="inline"><input type="radio" name="role" value="PROFESSIONAL" [(ngModel)]="role" /> Barbero</label>
        </fieldset>
      }
      <label>Correo <input name="email" type="email" [(ngModel)]="email" required autocomplete="email" /></label>
      <label>
        Contraseña
        <input name="password" type="password" [(ngModel)]="password" required minlength="8" maxlength="72"
               [autocomplete]="registering() ? 'new-password' : 'current-password'" />
      </label>
      @if (error()) {
        <p class="error" role="alert">{{ error() }}</p>
      }
      <button type="submit" [disabled]="busy()">{{ registering() ? 'Crear cuenta' : 'Entrar' }}</button>
    </form>
    <p>
      <button type="button" class="link" (click)="registering.set(!registering()); error.set('')">
        {{ registering() ? 'Ya tengo cuenta' : 'No tengo cuenta: registrarme' }}
      </button>
    </p>
  `,
})
export class Login {
  private auth = inject(Auth);
  registering = signal(false);
  busy = signal(false);
  error = signal('');
  name = '';
  email = '';
  password = '';
  role: Role = 'CLIENT';

  submit() {
    this.error.set('');
    this.busy.set(true);
    const login$ = this.auth.login(this.email, this.password);
    const flow$ = this.registering()
      ? this.auth.register(this.name, this.email, this.password, this.role).pipe(switchMap(() => login$))
      : login$;
    flow$.subscribe({
      next: (r) => this.auth.start(r.accessToken),
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.error.set(
          e.status === 401 ? 'Correo o contraseña incorrectos.'
          : e.status === 409 ? 'Ya existe una cuenta con ese correo.'
          : e.status === 400 ? 'Revisa los datos: la contraseña necesita al menos 8 caracteres.'
          : 'No se pudo conectar. Intenta de nuevo.',
        );
      },
    });
  }
}
