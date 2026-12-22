import { Injectable, inject, signal } from '@angular/core';
import { Client, StompSubscription } from '@stomp/stompjs';
import { Observable } from 'rxjs';
import { Session } from './session';

interface Channel { listeners: Set<(value: unknown) => void>; subscription?: StompSubscription }

/** Collegamento in tempo reale con il server; se cade si ricollega da solo e riprende gli ascolti. */
@Injectable({ providedIn: 'root' })
export class Live {
  private readonly session = inject(Session);
  private readonly channels = new Map<string, Channel>();
  private client?: Client;

  readonly connected = signal(false);
  /** Cresce a ogni nuovo collegamento: chi mostra dati li rilegge, perché può averne persi. */
  readonly connections = signal(0);

  start(): void {
    if (this.client) return;
    const address = location.origin.replace(/^http/, 'ws') + '/ws';
    this.client = new Client({
      brokerURL: address, reconnectDelay: 3000, heartbeatIncoming: 15000, heartbeatOutgoing: 15000,
      onConnect: () => {
        for (const [name, channel] of this.channels) this.subscribe(name, channel);
        this.connected.set(true);
        this.connections.update((n) => n + 1);
      },
      onWebSocketClose: () => {
        const wasConnected = this.connected();
        this.connected.set(false);
        for (const channel of this.channels.values()) channel.subscription = undefined;
        // Può essere finita la sessione: lo chiediamo al server
        if (!wasConnected && this.client) void this.session.refresh();
      },
    });
    this.client.activate();
  }

  stop(): void {
    const client = this.client;
    this.client = undefined;
    this.connected.set(false);
    void client?.deactivate();
  }

  /** Ascolta un canale finché qualcuno è interessato. */
  watch<T>(name: string): Observable<T> {
    return new Observable<T>((observer) => {
      let channel = this.channels.get(name);
      if (!channel) this.channels.set(name, (channel = { listeners: new Set() }));
      const listener = (value: unknown) => observer.next(value as T);
      channel.listeners.add(listener);
      if (this.connected()) this.subscribe(name, channel);
      return () => {
        channel.listeners.delete(listener);
        if (channel.listeners.size > 0) return;
        if (this.connected()) channel.subscription?.unsubscribe();
        this.channels.delete(name);
      };
    });
  }

  private subscribe(name: string, channel: Channel): void {
    channel.subscription ??= this.client?.subscribe(name, (frame) => {
      const value: unknown = JSON.parse(frame.body);
      for (const listener of channel.listeners) listener(value);
    });
  }
}
