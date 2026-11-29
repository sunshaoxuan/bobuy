# Product archive save performance and private management note candidate

## Authorized boundary and acceptance

Base revision: `11c9e1830fd214ad4cab7faa0fe5885f9bf66f2b`. This candidate is limited to the existing merchant product archive editor/save, its checkpoint restoration, an additive private note column, and directly affected tests. It does not alter cart, public catalog content, product identity, price, stock, publication, or deployment.

Functional and visual acceptance follows `docs/ui-ux-guidelines.md`: preserve the editor's existing Ant form style; four translated labels; keyboard label; mobile controls at least 44px; no horizontal overflow at 360/390px; at least 6px adjacent-action gap; at least 3px text safe area; and real 360×844, 390×844, and 1280×800 browser inspection of the changed region, console, and save request when the local application stack is available.

Minimum verification: single request/save and reload/clear; omitted note preservation on legacy/AI inputs; 2000-character boundary; other-merchant rejection; public serialization non-disclosure; stale version; atomic failed batch; checkpoint restore; batch preview remains explicit; targeted panel tests; migration idempotence; and same-fixture query/request/allocation evidence.

## Reproducible baseline (source-bound)

Normal single submit in `ProductCatalogPanel.saveOne` called `POST /preview` and then `PUT /product-catalog`: **2 requests**. The `PUT` path called `preview(values)` again after taking the owner lock, then reloaded/validated every row under product locks. For a fixture of `N` products with no sources, the save path performed per-row unlocked preview reads, per-row locked reads, and per-row product plus recovery flushes. `profile` then re-read source associations per returned row. Source ownership used one post lookup per source.

The reproducible comparison fixture is one merchant, `N ∈ {1,100}`, one reviewed input per product, no gallery changes, no recommendation sources, and one stale-version variant at row 100. Capture Hibernate statistics (`prepareStatementCount`, transaction count) and JFR `jdk.ObjectAllocationInNewTLAB`/`jdk.ObjectAllocationOutsideTLAB` for one warm-up plus five measured transactions. Do not use production data.

## Candidate behavior and expected deltas

* Single submit sends only the reviewed `PUT`; explicit bulk preview and restore remain separate operations. Request count changes **2 → 1**.
* Server save validates once under deterministic product locks; it no longer performs the unlocked preview pass.
* One owner-scoped join projects only product and source IDs; results are shared by checkpoints and save responses.
* Product writes use one flush and recovery rows use one batch flush instead of two flushes per row. The transaction remains atomic; response construction does not reload source rows.
* The optional note is merchant-only, preserves exact nonblank text, clears on blank input, and is preserved when omitted (`null`) by legacy/AI/import inputs. Private sidecar checkpoint fields distinguish old snapshots from intentionally empty new snapshots; public projections never receive it.

Actual database SQL and allocation figures require the backend dependencies/runtime. The local Maven repository lacked the Spring Boot parent and Maven Central returned HTTP 403, so no honest Hibernate/JFR measurement could be produced in this environment. Request count is directly asserted by the panel test. This is a measurement limitation, not an estimated SQL result.

## Migration and rollback

`V58__product_management_note.sql` is additive and uses `ADD COLUMN IF NOT EXISTS`; old applications ignore the nullable column. Application rollback keeps the column and data. No database reversal or production action is authorized or performed.

## 2026-11-29 review follow-up

- Recovery notes use private sidecar columns with an explicit presence bit: old checkpoints preserve the current note, while a new checkpoint can intentionally restore `null`. Publication/audit DTO state does not contain the private field.
- Nonblank note text is stored byte-for-byte (including leading/trailing whitespace and newlines); omitted/JSON `null` preserves and blank clears. Save responses retain the existing product-ID order.
- Save media admission deduplicates IDs and uses owner-scoped projections capped at 1,000 IDs per query, and restore uses the same owner-scoped ID-only check. Source membership uses one ordered join projection rather than loading item/post records.
- The coordinator measured JDBC prepared statements, flush counts and allocation on the request thread with an identical local H2 fixture.
- The coordinator ran focused backend and frontend tests and exercised V58/V59 twice in PostgreSQL temporary tables.

## Measured comparison on 2026-11-30

Identical local H2 fixture with one merchant, one recommendation reference per product, no gallery changes, two warm runs and five measured service transactions for each size. Values are medians. The allocations reflect cumulative bytes allocated on the request thread, which is a separate metric from heap peak. Timings depend on the local test environment.

| Rows | Prepared statements | Hibernate flushes | Thread allocated bytes |
| --- | --- | --- | --- |
| 1 | 10 to 6 | 3 to 3 | 998,072 to 230,896 |
| 100 | 802 to 402 | 201 to 3 | 108,911,600 to 16,862,776 |

Chrome against the actual candidate frontend with synthetic API responses covered 360, 390 and 1280 pixels. Note entry, one PUT, reload and no preview request passed. The focused catalogue, automated save, recovery and frontend suites passed. Both additive migrations were verified twice on temporary PostgreSQL tables and rolled back.
