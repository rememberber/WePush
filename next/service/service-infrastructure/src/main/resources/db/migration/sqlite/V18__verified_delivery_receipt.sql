CREATE TABLE verified_delivery_receipt (
    run_id TEXT NOT NULL,
    workspace_id TEXT NOT NULL REFERENCES workspace(id) ON DELETE CASCADE,
    item_id TEXT NOT NULL,
    attempts INTEGER NOT NULL,
    reference TEXT NOT NULL,
    delivery_status TEXT NOT NULL CHECK (delivery_status IN ('DELIVERED','DELIVERY_FAILED','UNKNOWN')),
    checked_at TEXT NOT NULL,
    PRIMARY KEY (run_id,item_id),
    FOREIGN KEY (run_id,item_id) REFERENCES run_item_result(run_id,item_id) ON DELETE CASCADE
);
