try {
    $Response = Invoke-WebRequest `
        -Uri $PaymentUrl `
        -UseBasicParsing `
        -Headers @{
            Authorization = "Bearer $AccessToken"
            "X-Correlation-Id" = "prov4cv-s03-valid-token"
        } `
        -ErrorAction Stop

    Write-Host "HTTP $($Response.StatusCode)"
}
catch {
    if ($_.Exception.Response) {
        Write-Host "HTTP $([int]$_.Exception.Response.StatusCode)"
    }
    else {
        throw
    }
}