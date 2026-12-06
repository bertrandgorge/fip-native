# fip-native

Une app Android native, minimaliste, pour écouter Fip, France Musique et France Inter. Elle est compatible Android Auto.

Version native de [bertrandgorge/fip](https://github.com/bertrandgorge/fip) ([version web en ligne](https://bertrandgorge.github.io/fip/)) : elle lève la limite de la web app avec Android Auto et avec les boutons suivant/précédent.

**Présentation et installation (avec Obtainium) : https://bertrandgorge.github.io/fip-native/**

![Fip dans Android Auto](docs/images/android-auto.jpg)

## Fonctionnalités

- **Stations** : Fip et ses webradios, France Musique et ses webradios, La musique d'Inter, France Inter, France Info et France Culture (`data/Stations.kt`). Lecture en local du flux HLS hifi.
- **Suivant / précédent** (Bluetooth, casque, volant, notification, Android Auto) : ces boutons passent d'une station à l'autre en boucle (`playback/StationPlayer.kt`).
- **Chromecast** : bouton Cast à droite des boutons de lecture. L'app envoie le flux AAC Icecast au récepteur multimédia par défaut de Google. Les touches de volume du téléphone règlent le Chromecast, et l'app se reconnecte seule après une coupure wifi.
- **Titre en cours** via l'[API GraphQL Radio France](https://developers.radiofrance.fr/doc). Le titre est redemandé à la fin prévue du morceau, ou toutes les 30 s. Sur les radios parlées, l'app affiche l'émission en cours.
- **Titres passés** : bouton horloge à gauche de « précédent ». La requête `grid` de l'API est limitée à 24 h et 100 éléments par appel : l'app interroge des tranches de 4 h en parallèle et redécoupe celles qui atteignent la limite (`data/RadioFranceApi.kt`). Chaque titre propose une recherche YouTube Music, Spotify, Deezer ou Apple Music (`ui/HistorySheet.kt`).
- **Pochette** : l'API Radio France n'en fournit pas. L'app la cherche dans l'API publique iTunes Search, sans clé.
- **Écran de verrouillage, notification, Bluetooth (AVRCP)** : titre, artiste et pochette, via la MediaSession Media3.
- **Économiseur d'écran** (DreamService) : affiche l'heure, la station, le titre et la pochette. Le bloc se déplace toutes les minutes.
- **Android Auto** : arborescence Fip / France Musique / Radio France, lecture et suivant/précédent.

## Configuration

Il faut un token pour l'API Radio France : on le demande sur https://developers.radiofrance.fr. Mettez-le dans `local.properties`, à la racine (ce fichier n'est pas versionné) :

```properties
radiofrance.token=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
```

Sans token, la lecture fonctionne, mais l'app n'affiche que le nom de la station.

## Compilation

Ouvrez le dossier dans Android Studio. Le JDK 17 et le SDK 35 sont nécessaires.
En ligne de commande : `./gradlew assembleDebug` (ou `gradlew.bat assembleDebug` sous Windows).

## Tester

- **Android Auto** : sur le téléphone, ouvrez Android Auto › Paramètres. Touchez « Version » plusieurs fois pour activer le mode développeur. Ensuite, dans le menu ⋮ › Paramètres développeur, cochez « Sources inconnues ». Pour tester sans voiture, utilisez le [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu).
- **Économiseur d'écran** : Paramètres › Affichage › Économiseur d'écran › « Fip – titre en cours ». Il s'affiche pendant la charge.

## Publier une version

Pousser un tag `vX.Y.Z` (`git tag v0.3.0 && git push origin v0.3.0`) : le workflow `.github/workflows/release.yml` compile l'APK signé et le publie dans une release GitHub, que suit Obtainium. Secrets nécessaires dans le dépôt : `RADIOFRANCE_TOKEN`, `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`.

Le site de présentation est dans `docs/` (GitHub Pages, branche `main`, dossier `/docs`).

## Architecture

```
data/      Stations, client API Radio France, recherche de pochette, état partagé (NowPlayingRepository)
playback/  PlaybackService (MediaLibraryService Media3 : ExoPlayer ⇄ CastPlayer, Android Auto),
           StationPlayer (next/prev = changement de station), CastOptionsProvider
ui/        Écran Compose
dream/     Économiseur d'écran
```

## Limites connues

- Pendant un Cast, les métadonnées s'affichent dans l'app, mais pas dans la notification ni dans Android Auto. Mettre à jour l'élément Cast relancerait le flux sur le récepteur.
