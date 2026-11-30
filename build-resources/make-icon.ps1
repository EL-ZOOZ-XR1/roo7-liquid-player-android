param(
    [Parameter(Mandatory = $true)][string]$Source,
    [Parameter(Mandatory = $true)][string]$Output
)

Add-Type -AssemblyName System.Drawing

$sourceImage = [System.Drawing.Image]::FromFile($Source)
$bmp = New-Object System.Drawing.Bitmap 256, 256
$gfx = [System.Drawing.Graphics]::FromImage($bmp)
$gfx.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
$gfx.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
$gfx.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
$gfx.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
$gfx.DrawImage($sourceImage, 0, 0, 256, 256)
$gfx.Dispose()
$sourceImage.Dispose()

$ms = New-Object System.IO.MemoryStream
$bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()
$pngBytes = $ms.ToArray()
$ms.Dispose()

$fs = [System.IO.File]::Open($Output, [System.IO.FileMode]::Create)
$writer = New-Object System.IO.BinaryWriter($fs)
$writer.Write([uint16]0)              # reserved
$writer.Write([uint16]1)              # type: icon
$writer.Write([uint16]1)              # image count
$writer.Write([byte]0)                # width = 256
$writer.Write([byte]0)                # height = 256
$writer.Write([byte]0)                # palette
$writer.Write([byte]0)                # reserved
$writer.Write([uint16]1)              # color planes
$writer.Write([uint16]32)             # bits per pixel
$writer.Write([uint32]$pngBytes.Length)
$writer.Write([uint32]22)             # offset of PNG data
$writer.Write($pngBytes)
$writer.Close()

Write-Host "[ROO7] Generated 256x256 icon: $Output"
