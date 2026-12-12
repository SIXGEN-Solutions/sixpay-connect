Set-Location $ProjectRoot

py scripts/verify_master_prompt_input_manifest.py
Write-Host "KCI03 FINAL MANIFEST EXIT CODE: $LASTEXITCODE"

py scripts/verify_master_engineering_prompt.py
Write-Host "KCI03 FINAL MASTER PROMPT EXIT CODE: $LASTEXITCODE"

py scripts/verify_documentation_final.py
Write-Host "KCI03 FINAL DOCUMENTATION EXIT CODE: $LASTEXITCODE"

py scripts/verify_repository_hygiene.py
Write-Host "KCI03 FINAL HYGIENE EXIT CODE: $LASTEXITCODE"

git diff --check
Write-Host "KCI03 FINAL DIFF CHECK EXIT CODE: $LASTEXITCODE"