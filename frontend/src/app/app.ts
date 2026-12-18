import { Component, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { Auth } from './auth';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet],
  template: `
    <header>
      <span class="brand">✂ Agenda</span>
      @if (auth.user()) {
        <button type="button" class="link" (click)="auth.logout()">Salir</button>
      }
    </header>
    <main>
      <router-outlet />
    </main>
  `,
})
export class App {
  auth = inject(Auth);
}
