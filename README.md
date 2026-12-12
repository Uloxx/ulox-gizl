# Block Dash (Fabric, Minecraft 26.2)

Duvarlar uzerine dogru gelir, bosluklardan gec, platformdan dusme. Practice ve 1v1 duel modu.

## Komutlar
- `/blockdash practice` : tek basina dene, ne kadar dayandigini olcer
- `/blockdash duel <oyuncu>` : 1v1, ilk 2 round alan kazanir
- `/blockdash stop` : oyunu bitirir, seni eski yerine geri koyar

Arena otomatik olarak bulundugun yerin ustunde (Y=230) kurulur, oyun bitince silinir. Sadece Overworld'de calisir.

## Jar'i derleme (GitHub Actions)
1. github.com'da yeni bir repo ac (private olabilir).
2. Bu klasorun ICINDEKI her seyi (`.github` klasoru dahil) repoya yukle.
3. Repoda "Actions" sekmesine gir, `build` isinin bitmesini bekle (yesil tik).
4. Bitince ise tikla, en alttaki "Artifacts" kismindan indir.
5. Zip'in icindeki `blockdash-1.0.0.jar` dosyasini `mods` klasorune koy (`-sources` olanini degil).

## Gerekenler
Fabric Loader + Fabric API (26.2 surumu), `mods` klasorunde.
