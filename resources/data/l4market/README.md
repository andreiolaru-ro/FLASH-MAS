# L4 market data

## hyperliquid_eda.ipynb

The exploratory data analysis of the Hyperliquid L4 data: it extracts the chosen days from the archives, converts them
to Parquet, and computes, with DuckDB, the statistics and tables (among them the agent profiles below).

## agent_profiles_sol_20251215.csv

One row per user active on SOL on 2025-12-15 (7,315 users), with activity statistics and the archetype assigned by the
exploratory data analysis. Read by `abms.l4Market.model.AgentProfile` (columns are found by name).

- Produced by the EDA notebook [`hyperliquid_eda.ipynb`](hyperliquid_eda.ipynb), in this folder (run in Google Colab,
  on the dataset copied to Google Drive); the notebook writes it as
  `eda_tables/sol/08_agent_profiles_sol_<timestamp>.csv`, and this copy comes from
  `08_agent_profiles_sol_20261130_181609_144.csv`.
- Derived from: Albers, Cucuringu, Howison, Shestopaloff, *An Open Book: Level 4 Order Book Data from the Hyperliquid
  Exchange* (2026), Zenodo, DOI [10.5281/zenodo.18184441](https://doi.org/10.5281/zenodo.18184441),
  licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
