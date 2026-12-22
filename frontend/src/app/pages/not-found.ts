import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

@Component({
  imports: [RouterLink],
  template: `<section class="panel auth"><h1>Pagina non trovata</h1><p>L'indirizzo è sbagliato o la pagina non esiste più.</p>
    <p><a class="button primary" routerLink="/">Torna all'inizio</a></p></section>`,
})
export class NotFound {}
