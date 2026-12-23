# Rebuilds app/src/main/assets/courses.json from current OpenStreetMap data (Windows PowerShell 5.1).
# Area: Orangeville and Guelph to Hamilton, the GTA and Durham, and Niagara (Ontario side only).
# After running, raise COURSE_DATA_VERSION in Data.kt so phones add the new courses on next launch.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$work = Join-Path ([IO.Path]::GetTempPath()) "fairway-osm"; New-Item -ItemType Directory -Force $work | Out-Null
$bbox = "43.00,-80.35,44.20,-78.70"
$queries = [ordered]@{
    "courses.json"  = "[out:json][timeout:300];(way[leisure=golf_course]($bbox);relation[leisure=golf_course]($bbox););out tags geom;"
    "features.json" = "[out:json][timeout:300];way[golf~`"^(hole|green|fairway|bunker|tee|water_hazard|lateral_water_hazard)$`"]($bbox);out tags geom;"
}
foreach ($name in $queries.Keys) {
    $done = $false
    foreach ($u in "https://overpass-api.de/api/interpreter", "https://maps.mail.ru/osm/tools/overpass/api/interpreter") {
        try {
            $r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri $u -Body @{ data = $queries[$name] } -UserAgent "FairwayON-course-data/0.1" -TimeoutSec 320
            if ($r.Content.TrimStart().StartsWith('{')) { [IO.File]::WriteAllText((Join-Path $work $name), $r.Content); $done = $true; break }
        } catch { Write-Host "$u failed: $($_.Exception.Message)" }
    }
    if (-not $done) { throw "Could not download $name; Overpass servers are busy, try again later." }
}
Add-Type -Path (Join-Path $PSScriptRoot "CourseBuilder.cs") -ReferencedAssemblies System.Web.Extensions, System.Core
[CourseBuilder]::Run((Join-Path $work "courses.json"), (Join-Path $work "features.json"),
    (Join-Path $root "app\src\main\assets\courses.json"), (Join-Path $PSScriptRoot "coverage-report.csv"))
