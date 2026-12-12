# fip-native

Une app Android native et minimaliste pour écouter **Fip, France Musique et les radios de Radio France**, sur le téléphone, en Bluetooth, sur Chromecast et dans **Android Auto**.

<table>
  <tr>
    <td align="center" valign="top" width="28%">
      <img src="docs/images/telephone.png" alt="L'application sur un téléphone : morceau en cours et boutons des stations"><br>
      <sub>Sur le téléphone</sub>
    </td>
    <td align="center" valign="top">
      <img src="docs/images/android-auto.jpg" alt="L'application dans Android Auto : titre, artiste, pochette et boutons de lecture"><br>
      <sub>Dans Android Auto</sub>
    </td>
  </tr>
</table>

## Pourquoi cette app ?

Ce projet est la version native de [bertrandgorge/fip](https://github.com/bertrandgorge/fip) ([version web en ligne](https://bertrandgorge.github.io/fip/)). La version web, sans installation, fonctionne sur téléphone comme sur ordinateur, avec le Chromecast et les boutons suivant/précédent d'un casque Bluetooth.

La différence principale, c'est **Android Auto** : une page web ne peut pas s'y intégrer. L'app native ajoute aussi :
- la **pochette de l'album** ;
- l'**historique des titres passés** ;
- un **Chromecast plus fiable** : réglage du volume avec les touches du téléphone et reconnexion automatique après une micro-coupure du wifi.

## Installer

L'app n'est pas sur le Play Store. Elle s'installe avec [Obtainium](https://obtainium.imranr.dev/), qui suit les releases GitHub du dépôt et propose les mises à jour.

👉 **Présentation et instructions d'installation : https://bertrandgorge.github.io/fip-native/**

## Ce que fait l'app

**Écouter**
- **Stations** : Fip et ses webradios, France Musique et ses webradios, La musique d'Inter, France Inter, France Info et France Culture. Un bouton par station sur l'écran principal. L'app lit le flux HLS en qualité hifi.
- **Suivant / précédent** : sur le casque, le volant, la notification ou dans Android Auto, ces boutons passent d'une station à l'autre, en boucle.
- **Chromecast** : bouton Cast à droite des boutons de lecture. Les touches de volume du téléphone règlent le Chromecast, et l'app se reconnecte seule après une coupure wifi.

**Savoir ce qui passe**
- **Titre en cours** : titre, artiste, album et année, mis à jour à la fin du morceau. Sur les radios parlées, l'app affiche l'émission en cours.
- **Pochette** : récupérée automatiquement.
- **Titres passés** : bouton horloge à gauche de « précédent ». Pour chaque titre, un lien lance la recherche dans YouTube Music, Spotify, Deezer ou Apple Music.

**Partout dans Android**
- **Écran de verrouillage, notification, Bluetooth** : titre, artiste et pochette.
- **Android Auto** : stations rangées en Fip / France Musique / Radio France, lecture et suivant/précédent.
- **Économiseur d'écran** : pendant la charge, affiche l'heure, la station, le titre et la pochette.

---

## Développement

### Prérequis

- Android Studio, JDK 17 et SDK Android 35.
- Un token pour l'[API Radio France](https://developers.radiofrance.fr), à demander sur le site développeurs. Mettez-le dans `local.properties` à la racine (ce fichier n'est pas versionné) :

  ```properties
  radiofrance.token=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
  ```

  Sans token, la lecture fonctionne, mais l'app n'affiche que le nom de la station.

### Compiler

Ouvrez le dossier dans Android Studio, ou en ligne de commande :

```sh
./gradlew assembleDebug        # gradlew.bat assembleDebug sous Windows
```

### Tester

- **Android Auto** : sur le téléphone, ouvrez Android Auto › Paramètres et touchez « Version » plusieurs fois pour activer le mode développeur. Dans le menu ⋮ › Paramètres développeur, cochez « Sources inconnues ». Pour tester sans voiture, utilisez le [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu).
- **Économiseur d'écran** : Paramètres › Affichage › Économiseur d'écran › « Fip – titre en cours ». Il s'affiche pendant la charge.

### Architecture

Le code est dans `app/src/main/java/com/github/bertrandgorge/fipnative/` :

```
data/      Stations, client API Radio France, recherche de pochette, état partagé (NowPlayingRepository)
playback/  PlaybackService (MediaLibraryService Media3 : ExoPlayer ⇄ CastPlayer, Android Auto),
           StationPlayer (suivant/précédent = changement de station), CastOptionsProvider
ui/        Écrans Compose (écran principal, titres passés)
dream/     Économiseur d'écran (DreamService)
```

Quelques choix techniques :

- **Liste des stations** : `data/Stations.kt`.
- **Titre en cours** : [API GraphQL Radio France](https://developers.radiofrance.fr/doc). L'app redemande le titre à la fin prévue du morceau, ou toutes les 30 s.
- **Titres passés** : la requête `grid` de l'API est limitée à 24 h et 100 éléments par appel. L'app interroge donc des tranches de 4 h en parallèle et redécoupe celles qui atteignent la limite (`data/RadioFranceApi.kt`, `ui/HistorySheet.kt`).
- **Pochettes** : l'API Radio France n'en fournit pas. L'app les cherche dans l'API publique iTunes Search, sans clé.
- **Chromecast** : l'app envoie le flux AAC Icecast au récepteur multimédia par défaut de Google.
- **Notification, écran de verrouillage, Bluetooth (AVRCP), Android Auto** : tout passe par la MediaSession Media3 du `PlaybackService`.

### Publier une version

Poussez un tag `vX.Y.Z` :

```sh
git tag v0.3.1 && git push origin v0.3.1
```

Le workflow `.github/workflows/release.yml` compile l'APK signé et le publie dans une release GitHub, que suit Obtainium. Le dépôt a besoin de ces secrets : `RADIOFRANCE_TOKEN`, `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`.

Le site de présentation est dans `docs/` (GitHub Pages, branche `main`, dossier `/docs`).

## Limites connues

- Pendant un Cast, les métadonnées s'affichent dans l'app, mais pas dans la notification ni dans Android Auto. Mettre à jour l'élément Cast relancerait le flux sur le récepteur.
