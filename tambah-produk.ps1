<#
Menambah atau memperbarui kartu di Muse Store dari tautan produk Lynk.

  .\tambah-produk.ps1 https://lynk.id/nrcois/kode -Harga "Rp15.000" -Platform "Windows dan Android"

Gunakan -Contoh untuk menampilkan contoh hasil di detail produk.

Bila LYNK_API_KEY terisi, nama dan deskripsi diambil dari API resmi Lynk sebagai isian awal.
Tanpa kunci itu, atau dengan -Manual, tautannya tidak dibaca dan isinya diketik sendiri.
#>
param(
  [Parameter(Mandatory)][string]$Tautan,
  [string]$Nama,
  [string]$Deskripsi,
  [string]$Jenis,
  [string]$Harga,
  [string]$Contoh,
  [string]$Platform,
  [switch]$Manual,
  [string]$Berkas = (Join-Path $PSScriptRoot 'produk.json')
)
$ErrorActionPreference = 'Stop'

if ($Tautan -cnotmatch '^https?://lynk\.id/(nrcois)/([a-zA-Z0-9_-]+)/?$') {
  throw 'Tautan harus seperti https://lynk.id/nrcois/kode'
}
$url = "https://lynk.id/$($Matches[1])/$($Matches[2])"
$kode = $Matches[2]

$daftar = @()
if (Test-Path -LiteralPath $Berkas) {
  $isi = [IO.File]::ReadAllText($Berkas) | ConvertFrom-Json
  $daftar = @($isi | Where-Object { $_ })
}
$lama = $daftar | Where-Object { $_.url -eq $url } | Select-Object -First 1
$awal = @{ Nama = $lama.name; Deskripsi = $lama.description; Jenis = $lama.type }

if ($env:LYNK_API_KEY -and -not $Manual) {
  $kepala = @{ Authorization = "Bearer $env:LYNK_API_KEY" }
  $produk = (Invoke-RestMethod "https://api.lynk.id/v1/blocks/$kode" -Headers $kepala).data
  $awal.Nama = $produk.name
  # Kartu hanya memuat baris pertama deskripsi.
  $baris = "$($produk.description_text)".Trim() -split '\r?\n' | Select-Object -First 1
  if ($baris) { $awal.Deskripsi = $baris }
}

function Read-Isian($label, $bawaan) {
  $jawab = Read-Host $(if ($bawaan) { "$label [$bawaan]" } else { $label })
  if ($jawab) { $jawab } else { $bawaan }
}
if (-not $Nama) { $Nama = Read-Isian 'Nama produk' $awal.Nama }
if (-not $PSBoundParameters.ContainsKey('Deskripsi')) { $Deskripsi = Read-Isian 'Manfaat dalam satu kalimat' $awal.Deskripsi }
if (-not $Jenis) { $Jenis = Read-Isian 'Jenis, misalnya Prompt atau Skill' $(if ($awal.Jenis) { $awal.Jenis } else { 'Prompt' }) }
if (-not "$Nama".Trim()) { throw 'Nama produk wajib diisi.' }

# Produk tampil sebagai baru selama 14 hari sejak tanggal ini. Memperbarui kartu tidak mengubahnya.
$masuk = if ($lama.added) { $lama.added } else { Get-Date -Format 'yyyy-MM-dd' }
$kartu = [pscustomobject][ordered]@{ type = "$Jenis".Trim(); name = "$Nama".Trim(); description = "$Deskripsi".Trim(); url = $url; added = $masuk }
# Saat kartu diedit, pertahankan rincian yang tidak diberikan lagi.
$rincian = @{ Harga = 'price'; Contoh = 'example'; Platform = 'platforms' }
foreach ($opsi in $rincian.Keys) {
  $kolom = $rincian[$opsi]
  $nilai = if ($PSBoundParameters.ContainsKey($opsi)) { $PSBoundParameters[$opsi] } else { $lama.$kolom }
  if ("$nilai".Trim()) { $kartu | Add-Member -NotePropertyName $kolom -NotePropertyValue "$nilai".Trim() }
}
$hasil = if ($lama) { @($daftar | ForEach-Object { if ($_.url -eq $url) { $kartu } else { $_ } }) } else { @($daftar) + $kartu }
[IO.File]::WriteAllText($Berkas, (ConvertTo-Json -InputObject @($hasil)) + "`n")

$kartu | Format-List
Write-Host 'Tersimpan. Kartu tampil di semua pengguna setelah produk.json di-push ke main.'
