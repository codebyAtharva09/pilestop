// F-DUPLICATE: this vehicle already got an alert for this incident.
forbid (principal, action, resource) when { context.alreadyAlerted };
