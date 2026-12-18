// F-WRONG-CARRIAGEWAY: the recipient is not behind the stop on the same carriageway, or its heading is more than 30 degrees off.
forbid (principal, action, resource) when { !context.sameCarriageway || !context.upstream || context.headingDeltaDeg > 30 };
