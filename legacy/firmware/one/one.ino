#include <Adafruit_ST7735.h>

#define TFT_CS 10
#define TFT_DC 9
#define TFT_RST 8

char mode = 'c';
char buttonMode = 'a'; //a = AI, s = Speech To Text, m = Music
String receivedData = "c00:00";
String oldData = "c00:00";
String firmwareVer = "0.12b";

Adafruit_ST7735 tft = Adafruit_ST7735(TFT_CS, TFT_DC, TFT_RST);

void setup() {
  // Starting the Bluetooth Serial Port
  Serial1.begin(9600);
  
  // The following lines are the initial setup for the display
  tft.initR(INITR_GREENTAB);
  tft.setRotation(ST7735_MADCTL_BGR);
  tft.invertDisplay(true);
  tft.setRotation(3);  

  tft.fillScreen(ST7735_BLACK);
  tft.setTextWrap(true);

  tft.setTextSize(1.5);
  tft.setCursor(0, 0);

  tft.setTextSize(2);
  tft.setCursor(15, 30);
  tft.setTextColor(ST7735_GREEN);
  tft.print("Connecting.");
  tft.setTextSize(1);
  tft.setCursor(50, 65);
  tft.setTextColor(ST7735_RED);
  tft.print("netrunners");

  // Attaching an interrupt to the button, for activating modes
  attachInterrupt(digitalPinToInterrupt(2), changeMode, RISING);
}

void loop() {
  // Reading the data sent to the HC-06 Module
  receivedData = Serial1.readString();
  // Checking the data in case it's corrupted and replacing it
  if(receivedData.length() < 1){ 
    receivedData = oldData;
  }


  if((receivedData[0] == 'c' || receivedData[0] == 'm' || receivedData[0] == 'a' || receivedData[0] == 's') && receivedData[0] != oldData[0]){
    // Swithing the mode, depending on the input
    mode = receivedData[0];
  }else if(receivedData[0] == 'b'){
    // Sending the battery status (NOT ACCURATE, MAY NOT BE TRUE)
    int batteryStatus = constrain(map(analogRead(A1), 940, 965, 0, 100), 0, 100);
    Serial1.println("b" + String(batteryStatus));
    receivedData = oldData;
  }else if(receivedData[0] == 'x'){
    // Receiving config data and sending the firmware version
    buttonMode = receivedData[1];
    Serial1.println("x" + firmwareVer);
    receivedData = "c" + receivedData.substring(2);
    mode = receivedData[0];
  }

  // Calling functions, depending on the mode selected
  switch(mode){
    case 'm':
      if(receivedData.substring(receivedData.indexOf("|", receivedData.indexOf("|") + 1) + 1) != oldData.substring(oldData.indexOf("|", oldData.indexOf("|") + 1) + 1)){
        printMusic();
      }
      break;
    case 'a':
      if(oldData.substring(1)[0] != receivedData.substring(1)[0]){
        printAI();
      }
      break;
    case 's':
      if(receivedData.substring(1, receivedData.length()) != oldData.substring(1, oldData.length())){
        printSTT();
      }
      break;
    case 'c':
      if(receivedData.substring(1, 6) != oldData.substring(1, 6)){
        printTime();
      }
      break;
  }  

  // Updating the old data
  oldData = receivedData;
}

void printTime(){
  // Showing the current time
  tft.setTextSize(5);
  tft.setCursor(7, 20);
  tft.fillScreen(ST7735_BLACK);
  tft.setTextColor(ST7735_WHITE);
  tft.print(receivedData.substring(1, 6));
  tft.setTextSize(1);
  tft.setCursor(50, 65);
  tft.setTextColor(ST7735_RED);
  tft.print("netrunners");
}

void printMusic(){
  // Showing the "now playing"
  tft.setTextSize(2);
  tft.setCursor(0, 25);
  tft.fillScreen(ST7735_BLACK);
  tft.setTextColor(ST7735_WHITE);
  if(receivedData.substring(receivedData.indexOf("|")+1, receivedData.indexOf("|", receivedData.indexOf("|") + 1)).length()>13){
    tft.print(receivedData.substring(receivedData.indexOf("|")+1, receivedData.indexOf("|", receivedData.indexOf("|") + 1)).substring(0, 10) + "...");
  }else{
    tft.print(receivedData.substring(receivedData.indexOf("|")+1, receivedData.indexOf("|", receivedData.indexOf("|") + 1)));
  }
  tft.setTextSize(1);
  tft.setCursor(0, 45);
  tft.setTextColor(ST7735_RED);
  if(receivedData.substring(1, receivedData.indexOf("|")).length() > 12){
    tft.print(receivedData.substring(1, receivedData.indexOf("|")).substring(0, 9) + "... - " + receivedData.substring(receivedData.indexOf("|", receivedData.indexOf("|") + 1) + 1));
  }else{
    tft.print(receivedData.substring(1, receivedData.indexOf("|")) + " - " + receivedData.substring(receivedData.indexOf("|", receivedData.indexOf("|") + 1) + 1));
  }
}

void printAI(){
  switch(receivedData.substring(1)[0]){
    // Telling the user that the AI is listening
    case 'l':
      tft.setTextSize(2);
      tft.setCursor(8, 30);
      tft.fillScreen(ST7735_BLACK);
      tft.setTextColor(ST7735_GREEN);
      tft.print("Listening...");
      break;
    // Telling the user that the app is waiting for the API result
    case 'w':
      tft.setTextSize(2);
      tft.setCursor(15, 30);
      tft.fillScreen(ST7735_BLACK);
      tft.setTextColor(ST7735_RED);
      tft.print("Responding.");
      break;
    // Giving the user the AI's response
    case 't':
      tft.fillScreen(ST7735_BLACK);
      tft.setTextSize(1);
      tft.setCursor(30, 1);
      tft.setTextColor(ST7735_GREEN);
      tft.print("ChatGPT's answer:");
      tft.setCursor(0, 15);
      tft.setTextColor(ST7735_WHITE);
      tft.print(receivedData.substring(2, receivedData.length()));
      break;
  }
}

void printSTT(){
  // Printing the Speech To Text output
  tft.fillScreen(ST7735_BLACK);
  tft.setTextSize(1);
  tft.setCursor(25, 1);
  tft.setTextColor(ST7735_RED);
  tft.print("Speech To Text mode");
  tft.setCursor(0, 15);
  tft.setTextColor(ST7735_WHITE);
  tft.print(receivedData.substring(1, receivedData.length()));
}

void changeMode(){
  // Telling the APP to switch modes on button press
  Serial1.println(buttonMode);
}