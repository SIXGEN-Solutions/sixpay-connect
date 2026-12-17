if ($RestoreListExitCode -eq 0) {
    docker exec $PgContainer rm -- "/tmp/$BackupName"
}