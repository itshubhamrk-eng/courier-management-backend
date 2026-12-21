# Finance — tick map

Which box on which menu allows which Finance action. Reference for the Finance switch
(plan `2026-12-21-finance-ticks.md`, spec `2026-12-21-menu-ticks-amendment-design.md`).

## Menus

| Menu code | Screen |
|---|---|
| `branch-wallet` | Branch Wallet (balance, recharge, manual credit / debit) |
| `wallet-transactions` | Wallet Transactions |
| `topup-requests` | Top-up Requests |
| `wallet-recharge-report` | Recharge Report |
| `finance-reports` | Finance Report (under Reports) |

## Boxes

| Action | Box | Server check after the switch | Before the switch |
|---|---|---|---|
| Open the screen / sidebar | **Read** on that menu | sidebar + route guard | role's assigned menus, else built-in rule |
| View wallet, summary | **Read** on `branch-wallet`, `wallet-transactions` or `finance-reports` | `BranchWalletController` `@ticks.canAny(...)` | any signed-in user (own branch) |
| View transactions | **Read** on `branch-wallet` or `wallet-transactions` | controller `@ticks.canAny(...)` | any signed-in user (own branch) |
| All-branch summary | **Read** on `finance-reports` or `branch-wallet`, and no own branch | controller `@ticks.canAny(...)`; service refuses a caller with a branch | company admin, finance user, or `REPORT_READ` |
| Recharge | **Create** on `branch-wallet` | `@ticks.can('branch-wallet','CREATE')`, never super / platform admin | any company user |
| Manual credit | **Update** on `branch-wallet` or `topup-requests` (approval credits) | `@ticks.canAny(...)` | company admin |
| Manual debit | **Update** on `branch-wallet` | `@ticks.can('branch-wallet','UPDATE')` | company admin |
| Raise top-up, upload proof | **Create** on `topup-requests` | `@ticks.can('topup-requests','CREATE')` | company admin, branch manager |
| List / view top-ups | **Read** on `topup-requests` | `@ticks.can('topup-requests','READ')` | company admin, branch manager |
| Approve / reject top-up | **Update** on `topup-requests` | `@ticks.can('topup-requests','UPDATE')` | company admin |
| Recharge report | **Read** on `wallet-recharge-report` | `@ticks.can(...,'READ')` | any company user (scoped) |
| Recharge report re-check | **Update** on `wallet-recharge-report` | `@ticks.can(...,'UPDATE')` | any company user (scoped) |
| Export CSV, receipt | **Download** on that menu | none: built in the browser; the button follows the tick | anyone on the screen |

Whose data: a user with an own branch (placement, else managed branch) reaches only it; a user
with none reaches every branch of the company and names one where needed. Admins as before.

## Not switched

| Methods | Why | Stays as |
|---|---|---|
| `WalletServiceImpl.getForBranch`, `summarise`, `periodSummary` | Dashboard wallet card, booking summary and branch statement call them for every user. The ticks sit on the controller instead. | `isAuthenticated()`, own-branch scope |
| System postings (`debitFor*`, `creditFor*`, `creditCommission`, `reverseForShipment`, `refundBookingDebit`, `repostShipment`, webhook / reconciliation) | Booking, delivery and payment flows, not menu actions. | as today |

## Seed (`V193__finance_tick_seed.sql`)

Role ticks equal what the role could really do (`finance-baseline.json`; proof in
`FinanceAccessBaselineTest`):

- Read on a menu: kept as assigned; a role with no assigned menus gets the built-in rule.
- `branch-wallet`: Read + Download where the wallet showed; Create where the role holds
  `WALLET_RECHARGE`.
- `wallet-transactions`: Read + Download where the wallet showed.
- `topup-requests`: Read where the wallet showed for a company admin / branch manager; Create
  for a branch manager.
- `wallet-recharge-report`: Read + Update + Download for finance roles / branch manager with
  `WALLET_READ`.
- `finance-reports`: Read + Download for company admin / finance user / accounts with
  `REPORT_READ`.
- Update on `branch-wallet` / `topup-requests`: nobody (admins pass every tick).
- User rows only where the user really differs (granted / revoked `WALLET_*` or `REPORT_READ`).
- Every non-admin Finance User with a branch is listed in `tick_switch_report`: they no longer
  see all branches.
