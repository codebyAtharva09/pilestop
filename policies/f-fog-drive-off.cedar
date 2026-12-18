// F-FOG-DRIVE-OFF: Fog Drive is off on the recipient phone.
forbid (principal, action, resource) when { !context.fogDriveOn };
