// F-OUTSIDE-CORRIDOR: the recipient is not on a supported corridor.
forbid (principal, action, resource) when { !context.insideCorridor };
