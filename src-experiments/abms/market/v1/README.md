# Market Scenario `v1`: Paper Sequential Model

Implementation of the 5-agent limit order book (LOB) model from McGroarty, Booth, Gerding & Chinthalapati (2019), *"High frequency trading strategies, market fragility and price spikes: an agent based model perspective"*, Annals of Operations Research 282:217–244.

## Execution Model (`v1` vs `v2`)

- **`v1` (this package)** follows **Algorithm 1** sequentially: within each step `t`, `ShuffledStepWiseExecutor` (a local subclass of `StepWiseExecutor` inside `abms.market.v1.boot`) shuffles the awake agent order via `RandomContext`, each agent acts in turn, its order or cancellation executes **immediately** against the live `LimitOrderBook`, and fills are delivered immediately to both counterparties.
- **`v2`** (`abms.market.v2`) uses FLASH-MAS's synchronous batched `ActionRecord` + `validateAndExecutePendingActions` model.
- **Self-Trade Prevention** (not specified in the paper): when an incoming order in `LimitOrderBook.match` hits a resting order owned by the same agent, both quantities are reduced by the overlap without recording a self-trade or crossing the book.

## Package Structure

- `abms.market.v1.book`: `LimitOrderBook`, `Order`, `OrderSide`, `OrderType`, `TradeExecution`
- `abms.market.v1.context`: `MarketContext` (immediate execution & live order-book queries)
- `abms.market.v1.agents`: `TraderAgent` + the 5 paper agent types (`MarketMakerAgent`, `LiquidityConsumerAgent`, `MomentumTraderAgent`, `MeanReversionTraderAgent`, `NoiseTraderAgent`)
- `abms.market.v1.boot`: `MarketBoot`, `MarketGroup`, `MarketGroupLoader`, `MarketRunStats`, `ShuffledStepWiseExecutor`

## Where `v1` Intentionally Differs from the Printed Paper

Two mathematical typos in the paper's printed equations were corrected so the agents behave as described in the text. Momentum Eq. (5) is implemented literally as $v_t = |\text{roc}_t| \cdot W_{a,t}$, with a buy-side cash cap $\lfloor \max(0, \text{cash}) / p_t \rfloor$ matching Section 5.7 (p. 239: price spikes revert *"when the momentum traders begin to run out of cash"*):

1. **Equation (6): Mean Reversion EMA (`MeanReversionTraderAgent`)**
   - Printed paper: $\text{ema}_t = \text{ema}_{t-1} + \alpha (p_t - \text{ema}_{t-1})$ with $\alpha = 0.94$ (Table 2), which puts 94% weight on the newest price and almost zero smoothing.
   - Correction applied:
     $$\text{ema}_t = \alpha \cdot \text{ema}_{t-1} + (1 - \alpha) \cdot p_t = \text{ema}_{t-1} + (1 - \alpha)(p_t - \text{ema}_{t-1})$$
     so `0.94` retains 94% of prior history and updates 6% toward $p_t$.

2. **Equation (7): Noise Trader Log-Normal Order Size (`NoiseTraderAgent`)**
   - Printed paper: describes $v_t = \exp(\mu + \sigma u_v)$ as a log-normal distribution, but writes $u_v \sim U(0, 1)$. Because $u_v$ is always between `0` and `1`, order sizes stay stuck in a fixed narrow range ($[e^\mu, e^{\mu+\sigma}]$) instead of following a log-normal distribution.
   - Correction applied: draw $u_v \sim \mathcal{N}(0, 1)$ via `random().nextGaussian()`, so $\mu + \sigma u_v$ is normally distributed and $v_t$ is actually log-normal.

## Parameters Not Specified in the Paper (Chosen Defaults)

All parameters from Table 2 (p. 236) are used in `resources/config/market/v1-baseline.json5` and `resources/config/market/v1-full-day.json5`. The following parameters are **not given numeric values in McGroarty et al. (2019)** and are set as configurable defaults:

| Parameter | Default | Role |
|---|---|---|
| `count` (per agent type) | `1` each | Number of agents of each type |
| `initialDepthLevels`, `initialLevelVolume` | `10`, `100` | Initial seed rows and quantity per row at `t = 0` |
| `initialWealth` | `1000000.0` | Starting wealth $W_{a,0}$ for all agents (used by Momentum Eq. 5 and profit and loss tracking) |
| `stdDevThresholdMultiplier` ($k$) | `2.0` | Standard-deviation trigger threshold in Algorithm 5 ($|p_t - \text{ema}_t| \ge k \sigma_t$) |
| `stdDevWindowSize` | `50` | Rolling window length for $\sigma_t$ in Algorithm 5 |

## Running

- Short baseline run (`10,000` steps, 1 agent/type): run `abms.market.v1.boot.MarketBoot` (defaults to `resources/config/market/v1-baseline.json5`).
- Multi-agent population (`100` agents, scaled $\delta_\tau / N_\tau$, 5 runs): pass `resources/config/market/v1-multi-agent.json5`.
- Full simulated day (`300,000` steps, `100` agents with L4 proportions): pass `resources/config/market/v1-full-day.json5` as the first argument.
