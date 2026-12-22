export type Side = 'BUY' | 'SELL';
export type OrderType = 'LIMIT' | 'MARKET';
export type CandleSource = 'REAL' | 'SIM' | 'TRADE';

export interface Ticker {
  symbol: string; base: string; label: string; priceDecimals: number; quantityDecimals: number;
  last: number | null; change: number | null; high: number | null; low: number | null; volume: number | null;
  reference: number | null; referenceChange: number | null; referenceLive: boolean; halted: boolean;
}
export type Level = [price: number, quantity: number];
export interface Book { bids: Level[]; asks: Level[] }
export interface MarketTrade { id: number; price: number; quantity: number; side: Side; at: string }
export interface MarketNews { book: Book; trades: MarketTrade[]; ticker: Ticker }
export interface Bar { time: number; open: number; high: number; low: number; close: number; volume: number; source: CandleSource }

export interface NewOrder { market: string; side: Side; type: OrderType; price: number | null; quantity: number; clientId: string }
export interface Order {
  id: number; market: string; side: Side; type: OrderType; price: number; average: number | null; quantity: number;
  filled: number; status: 'OPEN' | 'FILLED' | 'CANCELLED'; note: string | null; agentId: number | null;
  createdAt: string; closedAt: string | null;
}
export interface MyTrade { id: number; market: string; side: Side; price: number; quantity: number; value: number; fee: number; at: string }
export interface Movement { id: number; at: string; kind: 'DEPOSIT' | 'TRADE' | 'FEE'; asset: string; amount: number; tradeId: number | null }
export interface Page<T> { items: T[]; total: number; page: number; pages: number }

export interface Holding {
  asset: string; label: string; amount: number; reserved: number; available: number; price: number | null;
  value: number; averagePrice: number | null; result: number | null;
}
export interface Portfolio { equity: number; deposited: number; result: number; fee: number; holdings: Holding[] }

export interface StrategyParam { key: string; label: string; min: number; max: number; initial: number }
export interface Strategy { id: string; label: string; description: string; params: StrategyParam[] }
export type Params = Record<string, number>;

export interface Agent {
  id: number; name: string; market: string; strategy: string; strategyLabel: string; params: Params; interval: number;
  status: 'RUNNING' | 'PAUSED'; budget: number; cash: number; position: number; equity: number; result: number;
  trades: number; maxLossPct: number; createdAt: string;
}
export interface NewAgent {
  name: string; market: string; strategy: string; params: Params; interval: number; budget: number; maxLossPct: number;
}
export interface AgentLog { at: string; kind: string; message: string }
export interface CrewMessage { at: string; sender: string; receiver: string; market: string; performative: string; content: string }
export interface CrewMember { name: string; role: string; description: string; lastAction: string | null; at: string | null; actions: number }
export interface Crew { messages: CrewMessage[]; members: CrewMember[] }

export interface LabForm { market: string; days: number; strategy: string; params: Params }
export interface LabResult {
  totalReturn: number; holdReturn: number; maxDrawdown: number; holdDrawdown: number; trades: number; winRate: number;
  exposure: number; fees: number; equity: number[]; hold: number[];
}
export interface LabRun { params: Params; dataAt: string; result: LabResult; times: number[] }
export interface Attempt { params: Params; training: number; check: number; drawdown: number; trades: number }
export interface LabSearch {
  dataAt: string; tried: number; holdTraining: number; holdCheck: number; splitAt: number; best: Attempt[]; all: Attempt[];
}

export interface User { username: string; admin: boolean; alerts: number }
export interface Alert { id: number; at: string; ip: string; username: string; seen: boolean }

export interface AuditReport { at: string; ok: boolean; checks: { name: string; description: string; problems: number }[] }
export interface Overview {
  audit: AuditReport; markets: Ticker[]; priceProblem: string | null; users: number; agents: number;
  openOrders: number; trades: number; liveSessions: number;
}
export interface UserRow { id: number; username: string; role: string; enabled: boolean; createdAt: string }
export interface SecurityInfo { alerts: Alert[]; events: { at: string; actor: string; action: string; detail: string }[] }
