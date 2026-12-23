# Trinacria Trading

Una piattaforma di trading in tempo reale, con soldi finti e prezzi veri. Ogni iscritto riceve 10.000 € virtuali, compra e vende criptovalute, crea agenti che lavorano da soli e prova le strategie sui prezzi passati.

**Angular 22 · Java 21 · Spring Boot 4 · WebSocket · H2 o PostgreSQL**

![Il mercato, con il grafico, il libro degli ordini e il modulo per comprare](docs/mercato.png)

## Provalo

Serve solo [Java 21](https://adoptium.net/temurin/releases/?version=21). La prima volta scarica da solo Maven, Node.js e le librerie: servono internet e qualche minuto.

**Windows (PowerShell)**
```powershell
git clone https://github.com/GiuseppeGiuliani19/trinacria-trading
cd trinacria-trading
.\mvnw.cmd spring-boot:run
```

**Mac e Linux**
```bash
git clone https://github.com/GiuseppeGiuliani19/trinacria-trading
cd trinacria-trading
./mvnw spring-boot:run
```

Quando nella console compare «Mercato aperto», apri http://localhost:8080. Per fermarlo premi `Ctrl+C`.

### Primo giro
1. **Crea un account:** ricevi 10.000 € virtuali.
2. **Compra:** nel Mercato scegli «A mercato», scrivi `0,05` e premi «Compra BTC». C'è sempre qualcuno che vende.
3. **Prenota un prezzo:** con «Prezzo limite» l'ordine aspetta nel libro finché qualcuno lo accetta.
4. **Crea un agente:** in Agenti scegli una strategia e un budget. Nel diario spiega ogni decisione.
5. **Prova una strategia:** nel Laboratorio la confronti con chi compra e aspetta, sui prezzi veri di CoinGecko.

### Amministratore
Al primo avvio la console mostra **una volta sola** l'utente `admin` e la sua password casuale. Per sceglierla tu, imposta `ADMIN_PASSWORD` prima del primo avvio. Dal Controllo l'amministratore verifica i conti, sospende un mercato, disattiva un iscritto e legge gli avvisi di sicurezza.

Per ricominciare da zero, ferma il programma e cancella la cartella `data`.

## Come funziona

![Gli agenti e i messaggi tra Alice e Bob](docs/agenti.png)

- **Motore degli ordini:** un solo thread esegue tutte le operazioni, una alla volta. Vince il prezzo migliore e, a parità di prezzo, chi è arrivato prima. Così due ordini contemporanei non possono mai spendere gli stessi soldi.
- **Partita doppia:** ogni movimento è scritto in dare e in avere, come in banca. La somma di ogni valuta è sempre zero, e un controllo automatico lo verifica.
- **Agenti di sistema:** Bob legge i prezzi reali e li comunica ad Alice con messaggi `tell` e `ask`, come in Jason. Alice tiene sempre aperte offerte di acquisto e di vendita. Rosalia, Turi e Agata scambiano con caratteri diversi.
- **Agenti personali:** quattro strategie, un budget separato e uno stop automatico oltre la perdita massima scelta.
- **Laboratorio:** la decisione presa a una candela si esegue a quella dopo, con commissioni comprese. La ricerca sceglie i parametri sul primo 70% del periodo e li verifica sul resto, che non ha mai visto.
- **Tempo reale:** prezzi, libro, scambi e portafoglio arrivano via WebSocket, senza ricaricare la pagina.

| Cartella | Contenuto |
|---|---|
| `src/main/java/it/trinacria/market` | Libro degli ordini e motore |
| `…/account` | Saldi, partita doppia e controllo dei conti |
| `…/agent`, `…/lab`, `…/price` | Agenti, strategie e prezzi reali |
| `…/security`, `…/web` | Accessi, API e WebSocket |
| `frontend/src/app` | Interfaccia Angular |

## Sicurezza

- Delle password si salva solo l'hash (BCrypt). La sessione è in un cookie che JavaScript non può leggere.
- Dopo 5 password sbagliate dallo stesso indirizzo l'accesso si blocca per 15 minuti. Il proprietario e l'amministratore ricevono un avviso.
- Ognuno vede e tocca solo i propri ordini, saldi e agenti: per gli altri risultano inesistenti. Anche l'area Controllo risponde «non trovato» a chi non è amministratore.
- Protezione dalle richieste inviate da altri siti, regole severe su cosa può caricare la pagina, limiti a richieste, dimensioni e collegamenti.
- Sul tuo computer il programma ascolta solo da lì. Non usa nessuna chiave API.

**Limiti:** è un progetto didattico, non una borsa vera. Le crypto e gli euro sono finti. Mancano la verifica dell'email, il recupero della password e l'accesso in due passaggi. Il file del database H2 non è cifrato: lo protegge l'account del computer. Mentre il programma gira quel file cresce, circa 100 MB al giorno, e si ricompatta quando lo fermi con `Ctrl+C`. Per tenerlo sempre acceso usa PostgreSQL.

## Una demo online, gratis

[![Pubblica su Render](https://render.com/images/deploy-to-render-button.svg)](https://render.com/deploy?repo=https://github.com/GiuseppeGiuliani19/trinacria-trading)

Il pulsante legge `render.yaml` e il `Dockerfile`. La password di `admin` è casuale: la trovi su Render, in Environment, alla voce `ADMIN_PASSWORD`.

- **Dorme dopo 15 minuti senza visite.** La visita dopo aspetta un paio di minuti, e **account e dati si cancellano**: ogni pagina lo dice, e i motori di ricerca non la mostrano.
- **Una scheda aperta la tiene sveglia** e consuma le ore gratuite del mese, in comune con gli altri siti gratuiti dello stesso account.
- **Gli aggiornamenti si pubblicano a mano:** su Render, «Manual Deploy» e «Deploy latest commit».

## Configurazione

Tutto facoltativo, con variabili d'ambiente.

| Variabile | A cosa serve | Se manca |
|---|---|---|
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | Amministratore creato al primo avvio | `admin` e password casuale |
| `PORT` | Porta | `8080` |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | PostgreSQL, per esempio `jdbc:postgresql://localhost/trinacria` | File H2 in `data` |
| `SERVER_ADDRESS` | `0.0.0.0` per aprirlo alla rete | Solo questo computer |
| `COOKIE_SECURE` | `true` quando il sito è in HTTPS | `false` |
| `FORWARD_HEADERS` | `native` solo dietro un proxy, per riconoscere gli indirizzi veri | `none` |

Se lo pubblichi altrove, usa sempre un proxy HTTPS con `COOKIE_SECURE=true` e `FORWARD_HEADERS=native`. Su Render pensa a tutto `application-render.yml`.

## Sviluppo

```bash
./mvnw test                       # test del server
cd frontend && npm ci             # serve Node.js 24.15 o successivo
npm test -- --watch=false         # test dell'interfaccia
npm start                         # interfaccia su http://localhost:4200, con il server acceso
./mvnw spring-boot:run            # dalla cartella principale
```

L'interfaccia si compila solo la prima volta. Se la cambi, o dopo un `git pull`, aggiungi `-Pfrontend`: `./mvnw spring-boot:run -Pfrontend`. Su Windows usa `.\mvnw.cmd`.

Prezzi reali da [CoinGecko](https://www.coingecko.com). Grafici con [Lightweight Charts™](https://www.tradingview.com/lightweight-charts/) di TradingView. Niente di ciò che vedi è un consiglio finanziario.
