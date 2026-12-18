// F-AMBIGUOUS-ROAD: SnapToRoads or the corridor check cannot tell which road the recipient is on.
forbid (principal, action, resource) when { context.ambiguous || context.matchConfidencePct < 70 };
