"""Scan a whole DynamoDB table, page by page. One scan call returns at most 1 MB, so a bare scan() silently misses rows as
a table grows; every test script reads through this instead."""


def scan_all(table, **kwargs) -> list:
    items, start = [], None
    while True:
        r = table.scan(**kwargs, **({"ExclusiveStartKey": start} if start else {}))
        items += r.get("Items", [])
        start = r.get("LastEvaluatedKey")
        if not start:
            return items
