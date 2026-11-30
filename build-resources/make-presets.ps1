Add-Type -AssemblyName System.Drawing

$sources = @(
    'D:\PHOTOS\gemini-3-pro-image-preview-2k_a_cinematic_romantic_s.png',
    'D:\PHOTOS\gemini-3-pro-image-preview-2k_a_dark_dreamy_purple_a.png',
    'D:\Project ROO7\Gemini_Generated_Image_3mc30x3mc30x3mc3.jpeg'
)
$outDir = 'D:\Project ROO7\LAST\build-resources\presets'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

$codec = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() | Where-Object { $_.MimeType -eq 'image/jpeg' } | Select-Object -First 1
$params = New-Object System.Drawing.Imaging.EncoderParameters(1)
$params.Param[0] = New-Object System.Drawing.Imaging.EncoderParameter([System.Drawing.Imaging.Encoder]::Quality, 82L)

for ($i = 0; $i -lt $sources.Count; $i++) {
    $src = $sources[$i]
    if (-not (Test-Path $src)) { throw "Missing source image: $src" }
    $img = [System.Drawing.Image]::FromFile($src)
    $w = 1600
    $h = [int][math]::Round($img.Height * $w / $img.Width)
    $bmp = New-Object System.Drawing.Bitmap $w, $h
    $gfx = [System.Drawing.Graphics]::FromImage($bmp)
    $gfx.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $gfx.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $gfx.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
    $gfx.DrawImage($img, 0, 0, $w, $h)
    $gfx.Dispose()
    $img.Dispose()
    $out = Join-Path $outDir "preset-$i.jpg"
    $bmp.Save($out, $codec, $params)
    $bmp.Dispose()
    Write-Host "[ROO7] preset-$i.jpg : ${w}x${h} $([math]::Round((Get-Item $out).Length/1KB))KB"
}
