#!/bin/bash
SCRIPT_DIR="$(dirname "$0")"
ROOT_DIR=$(cd "${SCRIPT_DIR}/../.." && pwd);

REPO_DIR="$ROOT_DIR/commons-android"

source "${ROOT_DIR}/commons/sh/commons.sh";

echo ">> Converting Module Feature Graphic SVG to PNG '$*'..."

if [[ "$#" -lt 3 || "$#" -gt 4 ]]; then
  echo "> Wrong $# parameters '$*'!"
  echo "> Ex: 'app-android: ../commons-android/pub/module-feature-graphic.sh \"STM\" \"Montréal\" \"QC, Canada\";'"
  echo "> Ex: 'app-android: ../commons-android/pub/module-feature-graphic.sh \"Société de Transport\" \"de Montréal\" \"Montréal\" \"QC, Canada\";'"
  exit 1 # error
fi

setIsCI;

AGENCY_NAME_1=""
AGENCY_NAME_2=""
CITY=""
STATE_COUNTRY=""
if [[ "$#" -eq 3 ]]; then
  AGENCY_NAME_1=$1
  AGENCY_NAME_2=""
  CITY=$2
  STATE_COUNTRY=$3
else
  AGENCY_NAME_1=$1
  AGENCY_NAME_2=$2
  CITY=$3
  STATE_COUNTRY=$4
fi

# 17: "Community Transit" << too long
# 15: "MRC de Montcalm" << too long
MAX_AGENCY_LENGTH=14

MAX_CITY_LENGTH=77

if [[ -z "${AGENCY_NAME_1}" ]]; then
  echo "> No agency name provided '$AGENCY_NAME_1'!"
  exit 1 # error
elif [ "${#AGENCY_NAME_1}" -gt "$MAX_AGENCY_LENGTH" ]; then
  echo "> Provided agency name '$AGENCY_NAME_1'(${#AGENCY_NAME_1}) is too long (max:$MAX_AGENCY_LENGTH)!"
  exit 1 # error
fi
if [[ "$#" -eq 4 ]]; then
  if [[ -z "${AGENCY_NAME_2}" ]]; then
    echo "> No agency name provided '$AGENCY_NAME_2'!"
    exit 1 # error
  elif [ "${#AGENCY_NAME_2}" -gt "$MAX_AGENCY_LENGTH" ]; then
    echo "> Provided agency name '$AGENCY_NAME_2'(${#AGENCY_NAME_2}) is too long (max:$MAX_AGENCY_LENGTH)!"
    exit 1 # error
  fi
fi
if [[ -z "${CITY}" ]]; then
  echo "> No city provided '$CITY'!"
  exit 1 # error
elif [ "${#CITY}" -gt "$MAX_CITY_LENGTH" ]; then
  echo "> Provided city '$CITY'(${#CITY}) is too long (max:$MAX_CITY_LENGTH)!"
  exit 1 # error
fi
if [[ -z "${STATE_COUNTRY}" ]]; then
  echo "> No state, country provided '$STATE_COUNTRY'!"
  exit 1 # error
fi
echo " - agency name: '$AGENCY_NAME_1' '$AGENCY_NAME_2'"
echo " - city: '$CITY'"
echo " - state & country: '$STATE_COUNTRY'"

AGENCY_NAME_1="${AGENCY_NAME_1//&/\\&amp;}"; # escape "&" -> "\&amp;"
AGENCY_NAME_2="${AGENCY_NAME_2//&/\\&amp;}"; # escape "&" -> "\&amp;"
CITY="${CITY//&/\\&amp;}"; # escape "&" -> "\&amp;"
STATE_COUNTRY="${STATE_COUNTRY//&/\\&amp;}"; # escape "&" -> "\&amp;"

requireCommand "xmllint" "libxml2-utils";
requireCommand "jq";

APP_ANDROID_DIR="$ROOT_DIR/app-android";
RES_DIR="$APP_ANDROID_DIR/src/main/res";
GTFS_RDS_VALUES_GEN_FILE="$RES_DIR/values/gtfs_rts_values_gen.xml"; # do not change to avoid breaking compat w/ old modules
BIKE_STATION_VALUES_FILE="$RES_DIR/values/bike_station_values.xml";
AGENCY_JSON_FILE="$ROOT_DIR/config/gtfs/agency.json";
COLOR=""
TYPE=-1
EXT_TYPE=-1
if [ -f $GTFS_RDS_VALUES_GEN_FILE ]; then #1st because color computed
  echo "> Agency file: '$GTFS_RDS_VALUES_GEN_FILE'."
  COLOR=$(xmllint --xpath "//resources/string[@name='gtfs_rts_color']/text()" "$GTFS_RDS_VALUES_GEN_FILE")
  # https://github.com/mtransitapps/parser/blob/master/src/main/java/org/mtransit/parser/gtfs/data/GRouteType.kt
  TYPE=$(xmllint --xpath "//resources/integer[@name='gtfs_rts_agency_type']/text()" "$GTFS_RDS_VALUES_GEN_FILE" 2>/dev/null || echo "-1")
  EXT_TYPE=$(xmllint --xpath "//resources/integer[@name='gtfs_rts_agency_extended_type']/text()" "$GTFS_RDS_VALUES_GEN_FILE" 2>/dev/null || echo "-1")
elif [ -f $AGENCY_JSON_FILE ]; then
  echo "> Agency file: '$AGENCY_JSON_FILE'."
  # https://github.com/mtransitapps/parser/blob/master/src/main/java/org/mtransit/parser/gtfs/data/GRouteType.kt
  TYPE=$(jq '.target_route_type_id // -1' "$AGENCY_JSON_FILE")
  EXT_TYPE=$(jq -r '.extended_target_route_type_id // -1' "$AGENCY_JSON_FILE")
  COLOR=$(jq -r '.default_color // empty' "$AGENCY_JSON_FILE")
elif [ -f $BIKE_STATION_VALUES_FILE ]; then
  echo "> Agency file: '$BIKE_STATION_VALUES_FILE'."
  COLOR=$(xmllint --xpath "//resources/string[@name='bike_station_color']/text()" "$BIKE_STATION_VALUES_FILE")
  TYPE=$(xmllint --xpath "//resources/integer[@name='bike_station_agency_type']/text()" "$BIKE_STATION_VALUES_FILE")
else
  echo "> No agency file! (rds:$GTFS_RDS_VALUES_GEN_FILE|json:$AGENCY_JSON_FILE|bike:$BIKE_STATION_VALUES_FILE)"
  exit 1 # error
fi
echo " - color: $COLOR"
echo " - type: '$TYPE'"
echo " - extended type: '$EXT_TYPE'"
if [ -z "$TYPE" ] || [ "$TYPE" = "-1" ]; then
  echo "> No type found for agency!"
  exit 1 # error
fi
if [ -z "$COLOR" ]; then
  echo " > No color found for agency type!"
  exit 1 # error
fi

# https://github.com/mtransitapps/mtransit-for-android/blob/master/app-android/src/main/java/org/mtransit/android/data/DataSourceType.java

SOURCE_GIT_PATH="pub/module-feature-graphic*.svg" # inside commons-android
SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic.svg" # BASE (ALL TYPE LAYERS HIDDEN)
if [ "$TYPE" -eq 0 ]; then # LIGHT_RAIL
  SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-light-rail.svg"
  if [[ "$#" -eq 4 ]]; then
    SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-light-rail-2.svg"
  fi
elif [ "$TYPE" -eq 1 ]; then # SUBWAY
  SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-subway.svg"
  if [[ "$#" -eq 4 ]]; then
    SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-subway-2.svg"
  fi
elif [ "$TYPE" -eq 2 ]; then # TRAIN
  SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-train.svg"
  if [[ "$#" -eq 4 ]]; then
    SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-train-2.svg"
  fi
elif [ "$TYPE" -eq 3 ]; then # BUS
  SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-bus.svg"
  if [[ "$#" -eq 4 ]]; then
    SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-bus-2.svg"
  fi
elif [ "$TYPE" -eq 4 ]; then # FERRY
  SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-ferry.svg"
  if [[ "$#" -eq 4 ]]; then
    SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-ferry-2.svg"
  fi
elif [ "$TYPE" -eq 6 ]; then # GONDOLA
  SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-gondola.svg"
  if [[ "$#" -eq 4 ]]; then
    SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-gondola-2.svg"
  fi
elif [ "$TYPE" -eq 100 ]; then # BIKE
  SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-bike.svg"
  if [[ "$#" -eq 4 ]]; then
    SOURCE="$ROOT_DIR/commons-android/pub/module-feature-graphic-bike-2.svg"
  fi
else
  echo "Unexpected agency type '$TYPE'!"
  exit 1 # error
fi
echo " - svg: $SOURCE"
DEST="$APP_ANDROID_DIR/src/main/play/listings/en-US/graphics/feature-graphic/1.png"
echo " - png: $DEST"

WIDTH=1024
echo " - width: $WIDTH"
HEIGHT=500
echo " - height: $HEIGHT"

if [ "$IS_CI" = true ]; then
  echo " > Roboto fonts installed ($(fc-list | grep -i roboto | wc -l)):"
  fc-list | grep -i roboto;
fi

# https://fonts.google.com/specimen/Roboto
# https://fonts.google.com/specimen/Roboto+Condensed
FONT_INSTALLED=$(fc-list | grep -i roboto | grep -i condensed) # 'Roboto Condensed' & 'Roboto' font family used in SVGs
if [[ -z "${FONT_INSTALLED}" ]]; then
  echo "> Font need to be installed!."
  FONTS_OUTPUT_DIR1="fonts1"
  FONTS_OUTPUT_DIR2="fonts2"
  FONTS_USER_DIR="$HOME/.fonts"
  FONTS_USER_LOCAL_SHARE_DIR="$HOME/.local/share/fonts"

  FONTS_ZIP_FILE_1="$ROOT_DIR/commons-android/pub/fonts/Roboto.zip"
  FONT_FILE_SIZE=$(stat -c %s "$FONTS_ZIP_FILE_1");
  echo "> Font ZIP file size: $FONT_FILE_SIZE bytes"
  if head -c 200 "$FONTS_ZIP_FILE_1" | grep -aFq "version https://git-lfs.github.com/spec/"; then
    echo ">> Loading fonts from LFS...";
    FONTS_ZIP_FILE_1_RELATIVE="${FONTS_ZIP_FILE_1#"$REPO_DIR"/}";
    git -C "$REPO_DIR" lfs pull --include="$FONTS_ZIP_FILE_1_RELATIVE";
    checkResult $?;
    FONT_FILE_SIZE=$(stat -c %s "$FONTS_ZIP_FILE_1");
    echo "> Font ZIP file size: $FONT_FILE_SIZE bytes"
    echo ">> Loading fonts from LFS... DONE";
  fi
  echo "> Unzipping font ZIP file '$FONTS_ZIP_FILE_1' to '$FONTS_OUTPUT_DIR1'..."
  if [[ -d ${FONTS_OUTPUT_DIR1} ]]; then
    rm -r ${FONTS_OUTPUT_DIR1}
    checkResult $?
  fi
  unzip -j "$FONTS_ZIP_FILE_1" -d "$FONTS_OUTPUT_DIR1"
  checkResult $?
  echo "> Unzipping font ZIP file '$FONTS_ZIP_FILE_1' to '$FONTS_OUTPUT_DIR1'... DONE"

  echo "> Fonts to install in '$FONTS_OUTPUT_DIR1':"
  ls -l "$FONTS_OUTPUT_DIR1"/

  FONTS_ZIP_FILE_2="$ROOT_DIR/commons-android/pub/fonts/Roboto_Condensed.zip"
  FONT_FILE_SIZE=$(stat -c %s "$FONTS_ZIP_FILE_2");
  echo "> Font ZIP file size: $FONT_FILE_SIZE bytes"
  if head -c 200 "$FONTS_ZIP_FILE_2" | grep -aFq "version https://git-lfs.github.com/spec/"; then
    echo ">> Loading fonts from LFS...";
    FONTS_ZIP_FILE_2_RELATIVE="${FONTS_ZIP_FILE_2#"$REPO_DIR"/}";
    git -C "$REPO_DIR" lfs pull --include="$FONTS_ZIP_FILE_2_RELATIVE";
    checkResult $?;
    FONT_FILE_SIZE=$(stat -c %s "$FONTS_ZIP_FILE_2");
    echo "> Font ZIP file size: $FONT_FILE_SIZE bytes"
    echo ">> Loading fonts from LFS... DONE";
  fi
  echo "> Unzipping font ZIP file '$FONTS_ZIP_FILE_2' to '$FONTS_OUTPUT_DIR2'..."
  if [[ -d ${FONTS_OUTPUT_DIR2} ]]; then
    rm -r ${FONTS_OUTPUT_DIR2}
    checkResult $?
  fi
  unzip -j "$FONTS_ZIP_FILE_2" -d "$FONTS_OUTPUT_DIR2"
  checkResult $?
  echo "> Unzipping font ZIP file '$FONTS_ZIP_FILE_2' to '$FONTS_OUTPUT_DIR2'... DONE"

  echo "> Fonts to install in '$FONTS_OUTPUT_DIR2':"
  ls -l "$FONTS_OUTPUT_DIR2"/

  echo "> Installing fonts from '$FONTS_OUTPUT_DIR1' and '$FONTS_OUTPUT_DIR2'..."
  mkdir -p "$FONTS_USER_DIR"
  checkResult $?
  if [ ! -d "$FONTS_USER_DIR" ]; then
    echo "> User font directory '$FONTS_USER_DIR' does NOT exist!"
    exit 1 # error
  fi
  cp "$FONTS_OUTPUT_DIR1"/*.ttf "$FONTS_USER_DIR"
  checkResult $?
  # cp "$FONTS_OUTPUT_DIR1"/**/*.ttf "$FONTS_USER_DIR"
  # checkResult $?
  cp "$FONTS_OUTPUT_DIR2"/*.ttf "$FONTS_USER_DIR"
  checkResult $?
  # cp "$FONTS_OUTPUT_DIR2"/**/*.ttf "$FONTS_USER_DIR"
  # checkResult $?

  echo "> Installing fonts from '$FONTS_USER_LOCAL_SHARE_DIR'..."
  mkdir -p "$FONTS_USER_LOCAL_SHARE_DIR"
  checkResult $?
  if [ ! -d "$FONTS_USER_LOCAL_SHARE_DIR" ]; then
    echo "> User local share font directory '$FONTS_USER_LOCAL_SHARE_DIR' does NOT exist!"
    exit 1 # error
  fi
  cp "$FONTS_OUTPUT_DIR1"/*.ttf "$FONTS_USER_LOCAL_SHARE_DIR"
  checkResult $?
  # cp "$FONTS_OUTPUT_DIR1"/**/*.ttf "$FONTS_USER_LOCAL_SHARE_DIR"
  # checkResult $?
  cp "$FONTS_OUTPUT_DIR2"/*.ttf "$FONTS_USER_LOCAL_SHARE_DIR"
  checkResult $?
  # cp "$FONTS_OUTPUT_DIR2"/**/*.ttf "$FONTS_USER_LOCAL_SHARE_DIR"
  # checkResult $?

  rm -r $FONTS_OUTPUT_DIR1 # cleanup: delete unzip fonts
  checkResult $?
  rm -r $FONTS_OUTPUT_DIR2 # cleanup: delete unzip fonts
  checkResult $?
  FONT_INSTALLED=$(fc-list | grep -i roboto | grep -i condensed)
  if [[ -z "${FONT_INSTALLED}" ]]; then
    echo "> Font not installed! ('$FONT_INSTALLED')"
    exit 1 # error
  fi
  if [ "$IS_CI" = true ]; then
    echo " > Roboto fonts installed ($(fc-list | grep -i roboto | wc -l)):"
    fc-list | grep -i roboto;
  fi
  echo "> scan font directories with apparently valid caches..."
  fc-cache --verbose --force;
  checkResult $?
  echo "> scan font directories with apparently valid caches... DONE"
  echo "> Installing fonts from '$FONTS_OUTPUT_DIR'... DONE"
fi

if [ "$IS_CI" = true ]; then
  echo " > Roboto fonts installed ($(fc-list | grep -i roboto | wc -l)):"
  fc-list | grep -i roboto;
fi

requireCommand "inkscape";

if ! [ -x "$(command -v inkscape)" ]; then
  echo "> Inkscape not installed!"
  exit 1 # error
fi

INKSCAPE_VERSION=$(inkscape --version)
echo "> Inkscape version: $INKSCAPE_VERSION" # requires v1.1+
# https://inkscape.org/doc/inkscape-man.html
# https://wiki.inkscape.org/wiki/index.php/Using_the_Command_Line

echo "> Resetting file..."
git -C $ROOT_DIR/commons-android checkout "$SOURCE_GIT_PATH" #start fresh
echo "> Resetting file... DONE"

echo "> Setting file strings..."

if [[ "$#" -eq 3 ]]; then
  sed -i "s/MTAgency/${AGENCY_NAME_1//\//\\/}/g" $SOURCE;
  checkResult $?
else
  sed -i "s/MTAgency1/${AGENCY_NAME_1//\//\\/}/g" $SOURCE;
  checkResult $?
  sed -i "s/MTAgency2/${AGENCY_NAME_2//\//\\/}/g" $SOURCE;
  checkResult $?
fi
sed -i "s/MTCity/$CITY/g" $SOURCE;
checkResult $?
sed -i "s/MTStateCountry/$STATE_COUNTRY/g" $SOURCE;
checkResult $?
if [[ ! -z "${CIRCLECI}" ]]; then
  echo "CircleCI: no diff"; # get stucks?
else
  git -C $ROOT_DIR/commons-android diff --no-color "$SOURCE_GIT_PATH" || echo "no diff";
fi
echo "> Setting file strings... DONE";

echo "> Running inkscape..."
inkscape \
  "$SOURCE" \
  --export-area-page \
  --export-width=$WIDTH \
  --export-height=$HEIGHT \
  --export-background="#$COLOR" \
  --export-type=png \
  --export-filename="$DEST";
RESULT=$?
if [[ ${RESULT} -ne 0 ]]; then
  echo "> Error running Inkscape!"
  exit ${RESULT}
fi
echo "> Running inkscape... DONE"

echo "> Resetting file..."
git -C $ROOT_DIR/commons-android checkout "$SOURCE_GIT_PATH" #start fresh
echo "> Resetting file... DONE"

echo ">> Converting Module Feature Graphic SVG to PNG '$*'... DONE"
